// SPDX-License-Identifier: GPL-3.0-or-later
import assert from 'node:assert/strict'
import { readFileSync, readdirSync } from 'node:fs'
import { join } from 'node:path'
import { fileURLToPath } from 'node:url'
import { test } from 'node:test'
import { assets, catalog } from '../domain/fixtures.mjs'
import { tag, nfcController } from '../domain/stage-kits.mjs'
import { FakeMifareTagIo, FakeNtagTagIo, FakeNfcVTagIo, u1Fixture } from '../nfc/fakes.mjs'
import { SpoolSnapTapRuntime } from '../../entry/src/main/ets/app/SpoolSnapTapRuntime.ets'
import { PrinterEcosystem as Eco, HardwareState, TagAction, WriteStatus, UiServices, defaults }
  from '../../entry/src/main/ets/components/UiModels.ets'
import { DumpStore } from '../../entry/src/main/ets/domain/DumpStore.ets'
import { InMemorySettingsStore } from '../../entry/src/main/ets/domain/SettingsModels.ets'
import { InMemorySpoolLedger } from '../../entry/src/main/ets/domain/SpoolLedgerModels.ets'
import EntryAbility from '../../entry/src/main/ets/entryability/EntryAbility.ets'
import { NfcReaderBridge } from '../../entry/src/main/ets/nfc/io/NfcReaderBridge.ets'
import { bytes, hex } from '../../entry/src/main/ets/nfc/Bytes.ets'

assert.ok(assets && catalog, 'Sync real RFID assets before running the integration suite')
const marine = catalog.variants.find(v => v.nameEn === 'Marine Blue' && v.material === 'PLA Matte')
const dumps = new DumpStore(readFileSync(join(assets, 'dumps.bin')))
const root = fileURLToPath(new URL('../../', import.meta.url))

// Adapt the H2 fakes at the Kit boundary so the real bridge and all three Harmony drivers run.
function tagInfo(io) {
  const uid = Array.from(io.uid)
  const session = { connect: () => io.connect(), resetConnection: () => io.close() }
  if (io instanceof FakeMifareTagIo) {
    return { uid, technology: [tag.MIFARE_CLASSIC], classic: {
      ...session, getSectorCount: () => io.getSectorCount(),
      async authenticateSector(s, key, a) {
        if (!await io.authenticateSector(s, Uint8Array.from(key), a)) throw Object.assign(Error(), { code: 3100204 })
      },
      readSingleBlock: i => io.readSingleBlock(i),
      writeSingleBlock: (i, data) => io.writeSingleBlock(i, Uint8Array.from(data))
    } }
  }
  if (io instanceof FakeNtagTagIo) {
    return { uid, technology: [tag.MIFARE_ULTRALIGHT], ultra: {
      ...session, readMultiplePages: p => io.readMultiplePages(p),
      writeSinglePage: (p, data) => io.writeSinglePage(p, Uint8Array.from(data))
    } }
  }
  return { uid, technology: [tag.NFC_V], v: {
    ...session,
    async transmit([flags, cmd, ...args]) {
      if (flags & 32) assert.deepEqual(args.splice(0, 8), uid)
      if (cmd === 43) {
        const g = await io.getSystemInfo()
        return [0, 4, ...uid, g.blockCount - 1, g.blockSize - 1]
      }
      if (cmd === 32) return [0, ...await io.readSingleBlock(args[0])]
      assert.equal(cmd, 33)
      await io.writeSingleBlock(args[0], Uint8Array.from(args.slice(1)))
      return [0]
    }
  } }
}

async function setup(t, settings = defaults()) {
  const ledger = new InMemorySpoolLedger()
  const r = new SpoolSnapTapRuntime(ledger, new InMemorySettingsStore(settings), new NfcReaderBridge(), catalog, dumps)
  await r.initialize()
  r.bind()
  t.after(() => { r.cancel(); r.unbind() })
  return { r, ledger }
}

function request(eco, extra = {}) {
  return { variant: marine, settings: { ...defaults(), selectedEcosystemId: eco },
    tagIndex: 1, dualTagCount: 1, customWeightG: 500, ...extra }
}

async function tap(r, operation, io) {
  r.onTagDiscovered(tagInfo(io))
  const result = await operation
  assert.equal(io.connected, false)
  return result
}

test('UiServices uses real Marine Blue PLA Matte fusion and cached hardware preferences', async t => {
  const { r } = await setup(t, { ...defaults(), unsupportedMifareHardware: true })
  assert.equal(UiServices.actions, r)
  const [match] = UiServices.match(marine.lab, 'Bambu PLA Matte Marine Blue')
  assert.equal(match.variant.id, marine.id)
  assert.equal(match.mode, 'FULL_FUSION')
  assert.ok(match.reasonBadge)
  assert.equal(r.hardware(), HardwareState.NoClassic)
  await r.saveSettings(defaults())
  assert.equal(r.hardware(), HardwareState.Ready)
  t.mock.method(nfcController, 'isNfcOpen', () => false)
  assert.equal(r.hardware(), HardwareState.Disabled)
  t.mock.method(globalThis, 'canIUse', () => false)
  assert.equal(r.hardware(), HardwareState.NoHardware)
})

for (const [tagType, cuidAccessMode, acl] of [
  ['FUID', 'REUSABLE_8F0787', '878787'], ['CUID', 'REUSABLE_8F0787', '8F0787'], ['CUID', 'ORIGINAL_878787', '878787']
]) test('AMS verified Data48, backup and management ' + tagType + ' ' + acl, async t => {
  const settings = { ...defaults(), tagType, cuidAccessMode }
  const { r, ledger } = await setup(t, settings)
  const io = new FakeMifareTagIo(tagType)
  const out = await tap(r, r.write(request(Eco.AMS_COMPATIBLE, { settings })), io)
  assert.equal(out.status, WriteStatus.Success, out.detail)
  assert.equal(out.uidHex, hex(io.uid))
  assert.equal(out.record.accessMode, acl)
  assert.equal(hex(io.blocks[3].slice(6, 9)), acl)
  const [{ spool, allocations: [a] }] = await ledger.listSpools()
  assert.equal(spool.protocolId, Eco.AMS_COMPATIBLE)
  assert.equal(a.state, 'WRITTEN')
  assert.equal(a.uidHex, out.uidHex)
  const d = await tap(r, r.inspect(Eco.AMS_COMPATIBLE), io)
  assert.equal(d.uidHex, out.uidHex)
  assert.equal(d.canWipeCuid, tagType === 'CUID')
  assert.equal(d.canRestoreCuid, false)
  const writes = io.writes.length
  const backup = await r.manage(TagAction.Backup, d, settings)
  assert.equal(JSON.parse(backup.backup).rawData48, hex(dumps.readDump(a.dumpIndex).rawBytes768))
  assert.equal(io.writes.length, writes)
  if (tagType === 'FUID') {
    assert.equal((await r.manage(TagAction.Wipe, d, settings)).status, WriteStatus.Error)
    return
  }
  const wrong = new FakeMifareTagIo()
  const denied = await tap(r, r.manage(TagAction.Wipe, d, settings), wrong)
  assert.equal(denied.status, WriteStatus.Error)
  assert.deepEqual(wrong.writes, [])
  io.blocks[4][0] ^= 1
  const changed = await tap(r, r.manage(TagAction.Wipe, d, settings), io)
  assert.equal(changed.status, WriteStatus.Error)
  assert.equal(io.writes.length, writes)
  io.blocks[4][0] ^= 1
  io.blocks[3].set(bytes('FF0780'), 6)
  const recovery = await tap(r, r.inspect(Eco.AMS_COMPATIBLE), io)
  assert.equal(recovery.canRestoreCuid, true)
  assert.equal(recovery.canWipeCuid, false)
  const restored = await tap(r, r.manage(TagAction.Restore, recovery, settings), io)
  assert.equal(restored.status, WriteStatus.Success, restored.detail)
  assert.equal(hex(io.blocks[3].slice(6, 9)), acl)
  const again = await tap(r, r.inspect(Eco.AMS_COMPATIBLE), io)
  const wiped = await tap(r, r.manage(TagAction.Wipe, again, settings), io)
  assert.equal(wiped.status, WriteStatus.Success, wiped.detail)
  assert.equal(hex(io.uid), '11223344')
  assert.equal((await r.ledger())[0].status, 'EMPTY')
})

for (const eco of [Eco.CREALITY_CFS, Eco.QIDI_BOX, Eco.ANYCUBIC_ACE, Eco.ELEGOO, Eco.OPEN_PRINT_TAG,
  Eco.OPEN_TAG_3D, Eco.OPEN_SPOOL, Eco.TIGER_TAG]) {
  test(eco + ' verifies, inspects and records full physical UID', async t => {
    const { r, ledger } = await setup(t)
    const io = [Eco.CREALITY_CFS, Eco.QIDI_BOX].includes(eco) ? new FakeMifareTagIo() :
      eco === Eco.OPEN_PRINT_TAG ? new FakeNfcVTagIo() : new FakeNtagTagIo(504)
    const remainingWeightG = eco === Eco.OPEN_PRINT_TAG ? 123 : undefined
    const out = await tap(r, r.write(request(eco, { remainingWeightG })), io)
    assert.equal(out.status, WriteStatus.Success, out.detail)
    assert.equal(out.uidHex, hex(io.uid))
    const d = await tap(r, r.inspect(eco), io)
    assert.equal(d.ecosystem, eco)
    assert.equal(d.uidHex, out.uidHex)
    assert.equal(d.remainingWeightG, remainingWeightG)
    assert.equal(d.canWipeCuid, false)
    const [row] = await ledger.listSpools()
    assert.equal(row.spool.protocolId, eco)
    assert.equal(row.allocations[0].state, 'WRITTEN')
    assert.equal(row.allocations[0].uidHex, out.uidHex)
    assert.equal(out.record.spoolWeightG, 500)
    assert.equal(out.record.remainingWeightG, remainingWeightG)
    assert.deepEqual(await r.ledger(), [out.record])
  })
}

for (const eco of [Eco.CREALITY_CFS, Eco.AMS_COMPATIBLE]) {
  test(eco + ' rejects same-side retap and pairs both sides on a single spool', async t => {
    const { r, ledger } = await setup(t)
    const first = new FakeMifareTagIo()
    const second = new FakeMifareTagIo()
    second.blocks[0].set(bytes('0102030404'))
    const q = request(eco, { dualTagCount: 2 })
    const one = await tap(r, r.write(q), first)
    assert.equal(one.record.tagCount, 1)
    const next = { ...q, tagIndex: 2, previousUid: one.uidHex }
    assert.equal((await tap(r, r.write(next), first)).status, WriteStatus.Error)
    const two = await tap(r, r.write(next), second)
    assert.equal(two.status, WriteStatus.Success, two.detail)
    assert.equal(two.record.spoolId, one.record.spoolId)
    assert.equal(two.record.tagCount, 2)
    assert.equal((await ledger.listSpools()).length, 1)
    if (eco === Eco.CREALITY_CFS) assert.deepEqual(first.blocks.slice(4, 7), second.blocks.slice(4, 7))
  })
}

test('A failed ledger commit cannot release a physically verified AMS UID for reuse', async t => {
  const { r, ledger } = await setup(t)
  t.mock.method(ledger, 'markTagWritten', async () => { throw Error('Storage unavailable') })
  const io = new FakeMifareTagIo('FUID')
  const result = await tap(r, r.write(request(Eco.AMS_COMPATIBLE)), io)
  assert.equal(result.status, WriteStatus.Error)
  assert.deepEqual(await r.ledger(), [])
  const [{ allocations: [reserved] }] = await ledger.listSpools()
  assert.equal(reserved.uidHex, hex(io.uid))
  assert.equal(reserved.state, 'RESERVED')
})

test('FUID interruption keeps the reservation private, resumes only on the same tag and burns UID once', async t => {
  const { r, ledger } = await setup(t)
  const io = new FakeMifareTagIo('FUID')
  io.uidTear = true
  const q = request(Eco.AMS_COMPATIBLE)
  const interrupted = await tap(r, r.write(q), io)
  assert.equal(interrupted.status, 'PendingReTapFinish')
  assert.deepEqual(await r.ledger(), [])
  const wrong = new FakeMifareTagIo()
  assert.equal((await tap(r, r.write(q), wrong)).status, WriteStatus.Error)
  assert.deepEqual(wrong.writes, [])
  assert.equal((await tap(r, r.write(q), io)).status, WriteStatus.Success)
  assert.equal(io.writes.filter(i => i === 0).length, 1)
  assert.equal((await ledger.listSpools()).length, 1)
  assert.equal((await r.ledger()).length, 1)
})

test('NTAG213, wrong family and failed verification never enter the ledger', async t => {
  const { r, ledger } = await setup(t)
  const small = new FakeNtagTagIo(144)
  const out = await tap(r, r.write(request(Eco.OPEN_TAG_3D)), small)
  assert.notEqual(out.status, WriteStatus.Success)
  assert.match(out.detail, /NTAG215/)
  assert.deepEqual(small.writes, [])
  assert.equal((await tap(r, r.write(request(Eco.AMS_COMPATIBLE)), small)).status, WriteStatus.UnsupportedChip)
  for (const [io, eco] of [[new FakeMifareTagIo(), Eco.AMS_COMPATIBLE], [small, Eco.TIGER_TAG]]) {
    io.drop = true
    assert.equal((await tap(r, r.write(request(eco)), io)).status, WriteStatus.Error)
  }
  assert.deepEqual(await ledger.listSpools(), [])
})

test('Snapmaker U1 reads stock signature and captures firmware without any writes', async t => {
  const { r } = await setup(t)
  const io = new FakeMifareTagIo()
  const firmware = u1Fixture().firmwareDump()
  for (let i = 0; i < 64; i++) io.blocks[i] = firmware.slice(i * 16, i * 16 + 16)
  const q = request(Eco.SNAPMAKER_U1)
  const d = await tap(r, r.inspect(Eco.SNAPMAKER_U1), io)
  assert.equal(d.isReadOnlyStockSignature, true)
  assert.equal(d.spoolWeightG, 1000)
  const backup = await r.manage(TagAction.Backup, d, q.settings)
  assert.equal(JSON.parse(backup.backup).firmwareDump, hex(firmware))
  assert.equal((await r.write(q)).status, WriteStatus.ReadOnly)
  assert.deepEqual(io.writes, [])
  assert.deepEqual(await r.ledger(), [])
})

test('cancel settles waits, drops stale events and releases unverified AMS sides', async t => {
  const { r, ledger } = await setup(t)
  const io = new FakeMifareTagIo()
  const inspect = r.inspect(Eco.CREALITY_CFS)
  r.cancel()
  assert.equal(await inspect, undefined)
  const write = r.write(request(Eco.AMS_COMPATIBLE))
  r.cancel()
  r.onTagDiscovered(tagInfo(io))
  assert.equal((await write).status, WriteStatus.Error)
  assert.deepEqual(io.writes, [])
  const first = await tap(r, r.write(request(Eco.AMS_COMPATIBLE, { dualTagCount: 2 })), io)
  const next = r.write(request(Eco.AMS_COMPATIBLE, { tagIndex: 2, dualTagCount: 2, previousUid: first.uidHex }))
  r.cancel()
  assert.equal((await next).status, WriteStatus.Error)
  assert.deepEqual((await ledger.listSpools())[0].allocations.map(a => a.state), ['WRITTEN'])
})

test('Stage loads rawfiles, binds reader, persists RDB, settings and backup, detaches pending work', async t => {
  const ability = new EntryAbility()
  const context = ability.context
  const loaded = []
  context.resourceManager = { async getRawFileContent(name) {
    loaded.push(name)
    return readFileSync(join(assets, name.replace(/^rfid\//, '')))
  } }
  t.after(() => { context.db?.close(); delete globalThis.AppStorage })
  globalThis.AppStorage = { setOrCreate() {} }
  let reader
  t.mock.method(tag, 'on', (_, element, tech, listener) => { reader = listener })
  ability.onCreate({})
  await new Promise(resolve => ability.onWindowStageCreate({ loadContent: resolve }))
  ability.onForeground()
  assert.deepEqual(loaded, ['rfid/catalog.json', 'rfid/dumps.bin'])
  const r = UiServices.actions
  const q = request(Eco.OPEN_PRINT_TAG, { remainingWeightG: 0 })
  await r.saveSettings(q.settings)
  const io = new FakeNfcVTagIo()
  const result = r.write(q)
  reader(null, tagInfo(io))
  reader(null, tagInfo(io))
  const out = await result
  assert.equal(out.status, WriteStatus.Success, out.detail)
  const inspect = r.inspect(Eco.OPEN_PRINT_TAG)
  reader(null, tagInfo(io))
  const d = await inspect
  const backup = await r.manage(TagAction.Backup, d, q.settings)
  assert.equal(context.values.get(Eco.OPEN_PRINT_TAG + '-' + d.uidHex), backup.backup)
  const cuid = new FakeMifareTagIo()
  const settings = { ...defaults(), tagType: 'CUID' }
  const ams = await tap(r, r.write(request(Eco.AMS_COMPATIBLE, { settings })), cuid)
  assert.equal(ams.status, WriteStatus.Success, ams.detail)
  const pending = r.inspect(Eco.OPEN_PRINT_TAG)
  ability.onWindowStageDestroy()
  reader(null, tagInfo(io))
  assert.equal(await pending, undefined)
  assert.equal(UiServices.actions, undefined)
  assert.equal(UiServices.match, undefined)
  const reopened = await SpoolSnapTapRuntime.open(context)
  assert.equal(reopened.settings().selectedEcosystemId, Eco.OPEN_PRINT_TAG)
  const records = await reopened.ledger()
  assert.equal(records.find(s => s.protocolId === Eco.OPEN_PRINT_TAG).remainingWeightG, 0)
  assert.equal(records.find(s => s.protocolId === Eco.AMS_COMPATIBLE).accessMode, '8F0787')
  assert.equal((await tap(reopened, reopened.inspect(Eco.AMS_COMPATIBLE), cuid)).canWipeCuid, true)
})

test('Only native CoreVisionKit OCR is imported by HarmonyOS sources and packages', () => {
  const sources = readdirSync(root, { recursive: true }).filter(f => /\.(ets|ts)$|oh-package\.json5$/.test(f))
  for (const name of sources) {
    const text = readFileSync(join(root, name), 'utf8')
    assert.doesNotMatch(text, /com\.google\.mlkit|mlkit|google\.android\.gms|tflite|datatransport/i, name)
  }
  assert.match(readFileSync(join(root, 'entry/src/main/ets/vision/CoreVisionOcrService.ets'), 'utf8'),
    /import \{ textRecognition \} from '@kit.CoreVisionKit'/)
})
