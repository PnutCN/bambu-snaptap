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
  assert.equal((await r.ledger())[0].tagCount, 0)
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
  assert.equal(result.status, WriteStatus.WrittenLedgerFailed)
  assert.equal((await r.ledger())[0].tagCount, 0)
  const [{ allocations: [reserved] }] = await ledger.listSpools()
  assert.equal(reserved.uidHex, hex(io.uid))
  assert.equal(reserved.state, 'IN_FLIGHT')
})

test('FUID interruption shows a pending reservation, resumes only on the same tag and burns UID once', async t => {
  const { r, ledger } = await setup(t)
  const io = new FakeMifareTagIo('FUID')
  io.uidTear = true
  const q = request(Eco.AMS_COMPATIBLE)
  const interrupted = await tap(r, r.write(q), io)
  assert.equal(interrupted.status, 'PendingReTapFinish')
  const [pending] = await r.ledger()
  assert.equal(pending.tagCount, 0)
  assert.match(pending.pendingUids, /TEAR_PENDING/)
  const wrong = new FakeMifareTagIo()
  assert.equal((await tap(r, r.write(q), wrong)).status, WriteStatus.Error)
  assert.deepEqual(wrong.writes, [])
  assert.equal((await tap(r, r.write(q), io)).status, WriteStatus.Success)
  assert.equal(io.writes.filter(i => i === 0).length, 1)
  assert.equal((await ledger.listSpools()).length, 1)
  assert.equal((await r.ledger()).length, 1)
})

test('Wrong media are rejected and failed verification never counts as written', async t => {
  const { r, ledger } = await setup(t)
  const small = new FakeNtagTagIo(144)
  const out = await tap(r, r.write(request(Eco.OPEN_TAG_3D)), small)
  assert.notEqual(out.status, WriteStatus.Success)
  assert.match(out.detail, /NTAG215/)
  assert.deepEqual(small.writes, [])
  assert.equal((await tap(r, r.write(request(Eco.AMS_COMPATIBLE)), small)).status, WriteStatus.UnsupportedChip)
  for (const [io, eco] of [[new FakeMifareTagIo(), Eco.AMS_COMPATIBLE], [small, Eco.TIGER_TAG]]) {
    io.drop = true
    assert.equal((await tap(r, r.write(request(eco)), io)).status,
      eco === Eco.AMS_COMPATIBLE ? 'TearInterrupted' : WriteStatus.Error)
    r.cancel()
  }
  const [row] = await ledger.listSpools()
  assert.equal(row.allocations[0].state, 'TEAR_PENDING')
  assert.equal((await r.ledger())[0].tagCount, 0)
})

test('Snapmaker U1 reads stock signature and captures firmware without any writes', async t => {
  const { r } = await setup(t)
  const io = new FakeMifareTagIo()
  const firmware = u1Fixture().firmwareDump()
  for (let i = 0; i < 64; i++) io.blocks[i] = firmware.slice(i * 16, i * 16 + 16)
  const q = request(Eco.SNAPMAKER_U1)
  const d = await tap(r, r.inspect(Eco.SNAPMAKER_U1), io)
  assert.equal(d.isReadOnlyStockSignature, true)
  assert.equal(d.signatureStatus, 'INVALID')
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
  assert.equal(context.stores.get('spool_tag_backups').get(Eco.OPEN_PRINT_TAG + '-' + d.uidHex), backup.backup)
  assert.deepEqual(await r.listBackups(), [backup.backup])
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

const cuidSettings = { ...defaults(), tagType: 'CUID' }
const cuidRequest = (extra = {}) => request(Eco.AMS_COMPATIBLE, { settings: cuidSettings, ...extra })

test('failAt=11, dismiss and write a second FUID cannot burn the same UID twice', async t => {
  const { r, ledger } = await setup(t)
  const first = new FakeMifareTagIo('FUID')
  first.failAt = 11
  const q = request(Eco.AMS_COMPATIBLE, { dualTagCount: 2 })
  const failed = await tap(r, r.write(q), first)
  assert.equal(failed.status, 'TearInterrupted')
  assert.ok(first.burned)
  r.cancel()
  await new Promise(resolve => setImmediate(resolve))
  const [row] = await ledger.listSpools()
  assert.deepEqual(row.allocations.map(a => a.state), ['TEAR_PENDING'])
  assert.equal(row.allocations[0].uidHex, hex(first.uid))
  const second = new FakeMifareTagIo('FUID')
  const out = await tap(r, r.write(q), second)
  assert.equal(out.status, WriteStatus.Success)
  assert.notEqual(hex(second.uid), hex(first.uid))
})

test('Refusing to persist IN_FLIGHT prevents any RF mutation', async t => {
  const { r, ledger } = await setup(t)
  const io = new FakeMifareTagIo()
  t.mock.method(ledger, 'markProgress', async () => { throw Error('Database full') })
  assert.equal((await tap(r, r.write(cuidRequest()), io)).status, WriteStatus.Error)
  assert.deepEqual(io.writes, [])
  assert.deepEqual(await ledger.listSpools(), [])
})

for (const [kind, status, state] of [
  ['leaky', WriteStatus.LeakyCuidStopped, 'LEAKY_WRITTEN'],
  ['inconclusive', WriteStatus.SelfTestInconclusive, 'SELF_TEST_PENDING']
]) test('CUID ' + kind + ' self-test stops dual-tag writes and retains the UID', async t => {
  const { r, ledger } = await setup(t, cuidSettings)
  const io = new FakeMifareTagIo(kind)
  if (kind === 'inconclusive') {
    const auth = io.authenticateSector.bind(io)
    io.authenticateSector = async (...args) => {
      if (io.writes.includes(3) && args[0] === 0 && io.auth === 15) return false
      return auth(...args)
    }
  }
  const q = cuidRequest({ dualTagCount: 2 })
  const out = await tap(r, r.write(q), io)
  assert.equal(out.status, status)
  assert.equal(out.uidHex, hex(io.uid))
  const [row] = await ledger.listSpools()
  assert.deepEqual(row.allocations.map(a => a.state), [state])
  assert.ok(row.allocations[0].writtenAt)
  assert.equal((await r.ledger())[0].tagCount, 0)
  assert.equal(await r.markEmpty(row.spool.spoolId), false)
  assert.equal((await r.write({ ...q, tagIndex: 2, previousUid: out.uidHex })).status, WriteStatus.Error)
  if (kind === 'leaky') {
    const d = await tap(r, r.inspect(Eco.AMS_COMPATIBLE), io)
    assert.ok(d.canWipeCuid)
    assert.equal((await tap(r, r.manage(TagAction.Wipe, d, cuidSettings), io)).status, WriteStatus.Success)
    assert.equal((await r.ledger())[0].status, 'EMPTY')
  }
})

test('OpenTag3D to ACE on NTAG215 requires confirmation, same UID and unchanged data', async t => {
  const { r, ledger } = await setup(t)
  const io = new FakeNtagTagIo(504)
  const source = await tap(r, r.write(request(Eco.OPEN_TAG_3D)), io)
  assert.equal(source.status, WriteStatus.Success)
  const q = request(Eco.ANYCUBIC_ACE)
  io.writes = []
  const ask = await tap(r, r.write(q), io)
  assert.equal(ask.status, WriteStatus.RequiresOverwriteConfirmation)
  assert.deepEqual(io.writes, [])
  const approved = { ...q, confirmedUid: ask.uidHex }
  const wrong = new FakeNtagTagIo(504)
  wrong.uid[6]++
  assert.equal((await tap(r, r.write(approved), wrong)).status, WriteStatus.Error)
  assert.deepEqual(wrong.writes, [])
  io.memory[90] ^= 1
  assert.equal((await tap(r, r.write(approved), io)).status, WriteStatus.Error)
  assert.deepEqual(io.writes, [])
  assert.equal((await tap(r, r.write(q), io)).status, WriteStatus.RequiresOverwriteConfirmation)
  assert.deepEqual(io.writes, [])
  assert.equal((await tap(r, r.write(approved), io)).status, WriteStatus.Success)
  const rows = await ledger.listSpools()
  assert.deepEqual(rows.map(row => row.spool.status), ['EMPTY', 'ACTIVE'])
  assert.equal(rows[0].allocations[0].state, 'RECLAIMED')
  assert.equal((await tap(r, r.inspect(Eco.ANYCUBIC_ACE), io)).materialType, 'PLA Matte')
})

for (const eco of [Eco.CREALITY_CFS, Eco.QIDI_BOX, Eco.ANYCUBIC_ACE, Eco.ELEGOO, Eco.OPEN_PRINT_TAG,
  Eco.OPEN_TAG_3D, Eco.OPEN_SPOOL, Eco.TIGER_TAG]) {
  test(eco + ' refuses unrelated nonblank user memory with zero writes', async t => {
    const { r } = await setup(t)
    const io = [Eco.CREALITY_CFS, Eco.QIDI_BOX].includes(eco) ? new FakeMifareTagIo() :
      eco === Eco.OPEN_PRINT_TAG ? new FakeNfcVTagIo() : new FakeNtagTagIo(504)
    if (io.blocks) io.blocks[38][4] = 81
    else io.memory[234] = 81
    const result = await tap(r, r.write(request(eco)), io)
    assert.equal(result.status, WriteStatus.RequiresOverwriteConfirmation)
    assert.deepEqual(io.writes, [])
  })
}

test('A confirmed CUID retap retires only the old assignment after verifying the new UID', async t => {
  const { r, ledger } = await setup(t, cuidSettings)
  const io = new FakeMifareTagIo()
  const first = await tap(r, r.write(cuidRequest()), io)
  io.writes = []
  const ask = await tap(r, r.write(cuidRequest()), io)
  assert.equal(ask.status, WriteStatus.RequiresOverwriteConfirmation)
  assert.equal(ask.uidHex, first.uidHex)
  assert.deepEqual(io.writes, [])
  const approved = cuidRequest({ confirmedUid: ask.uidHex })
  const wrong = new FakeMifareTagIo()
  assert.equal((await tap(r, r.write(approved), wrong)).status, WriteStatus.Error)
  assert.deepEqual(wrong.writes, [])
  const result = await tap(r, r.write(approved), io)
  assert.equal(result.status, WriteStatus.Success, result.detail)
  assert.notEqual(result.uidHex, first.uidHex)
  assert.deepEqual((await ledger.listSpools()).map(r => r.allocations[0].state), ['RECLAIMED', 'WRITTEN'])
})

for (const failure of ['dropped-uid', 'block-7']) {
  test('CUID wipe after ' + failure + ' preserves allocation and can be inspected and resumed', async t => {
    const { r, ledger } = await setup(t, cuidSettings)
    const io = new FakeMifareTagIo()
    const out = await tap(r, r.write(cuidRequest()), io)
    const d = await tap(r, r.inspect(Eco.AMS_COMPATIBLE), io)
    const send = io.writeSingleBlock.bind(io)
    if (failure === 'block-7') io.failAt = 7
    else io.writeSingleBlock = async (i, b) => {
      if (i !== 0 || hex(b.slice(0, 4)) === out.uidHex) await send(i, b)
    }
    const failed = await tap(r, r.manage(TagAction.Wipe, d, cuidSettings), io)
    assert.equal(failed.status, WriteStatus.Error)
    assert.equal(hex(io.uid), out.uidHex)
    assert.equal((await ledger.listSpools())[0].allocations[0].state, 'WRITTEN')
    io.writeSingleBlock = send
    const mixed = await tap(r, r.inspect(Eco.AMS_COMPATIBLE), io)
    assert.ok(mixed.canWipeCuid)
    assert.equal(mixed.canRestoreCuid, false)
    assert.equal((await tap(r, r.manage(TagAction.Wipe, mixed, cuidSettings), io)).status, WriteStatus.Success)
    assert.notEqual(hex(io.uid), out.uidHex)
    const [row] = await r.ledger()
    assert.equal(row.tagCount, 0)
    assert.equal(row.status, 'EMPTY')
  })
}

test('A verified ACE tag with a failed DB commit is reconciled on restart without another RF write', async t => {
  const context = { resourceManager: { async getRawFileContent(name) {
    return readFileSync(join(assets, name.replace(/^rfid\//, '')))
  } } }
  const r = await SpoolSnapTapRuntime.open(context)
  t.after(() => context.db.close())
  context.db.exec("CREATE TRIGGER fail_tag BEFORE INSERT ON tag_allocations BEGIN SELECT RAISE(ABORT, 'full'); END")
  const io = new FakeNtagTagIo()
  const out = await tap(r, r.write(request(Eco.ANYCUBIC_ACE)), io)
  assert.equal(out.status, WriteStatus.WrittenLedgerFailed)
  assert.equal((await tap(r, r.inspect(Eco.ANYCUBIC_ACE), io)).materialType, 'PLA Matte')
  const writes = io.writes.length
  context.db.exec('DROP TRIGGER fail_tag')
  const reopened = await SpoolSnapTapRuntime.open(context)
  const [record] = await reopened.ledger()
  assert.equal(record.tagCount, 1)
  assert.equal(io.writes.length, writes)
  assert.ok(await reopened.markEmpty(record.spoolId))
  assert.equal((await reopened.ledger())[0].tagCount, 0)
})

test('NFC off, timeout, and genuine Classic without the Classic technology all settle waits', async t => {
  const { r } = await setup(t)
  const off = t.mock.method(nfcController, 'isNfcOpen', () => false)
  const q = request(Eco.AMS_COMPATIBLE)
  assert.equal((await r.write(q)).status, WriteStatus.ReaderUnavailable)
  off.mock.restore()
  t.mock.timers.enable({ apis: ['setTimeout'] })
  const wait = r.inspect(Eco.AMS_COMPATIBLE)
  t.mock.timers.tick(30001)
  assert.equal(await wait, undefined)
  assert.equal(r.readerError(), 'Timeout')
  for (const sak of [0, 8, 136]) {
    const inspect = r.inspect(Eco.AMS_COMPATIBLE)
    r.onTagDiscovered({ uid: [1, 2, 3, 4], technology: [tag.NFC_A], a: { getSak: () => sak, getAtqa: () => [4, 0] } })
    assert.equal(await inspect, undefined)
    assert.equal(r.hardware(), sak ? HardwareState.NoClassic : HardwareState.Ready)
  }
})

test('Camera swatch clamps small frames, ignores glare and grooves, and feeds the real matcher', async t => {
  const { centerRgb } = await import('../../entry/src/main/ets/vision/CoreVisionOcrService.ets')
  const { rgbToLab } = await import('../../entry/src/main/ets/domain/ColorMath.ets')
  await setup(t)
  const frame = (width, height, color) => ({
    getImageInfo: async () => ({ size: { width, height } }),
    async readPixels({ pixels, stride, region }) {
      const side = Math.min(48, width, height)
      assert.equal(stride, side * 4)
      assert.deepEqual(region, { x: Math.floor((width - side) / 2), y: Math.floor((height - side) / 2),
        size: { width: side, height: side } })
      const data = new Uint8Array(pixels)
      for (let i = 0; i < side * side; i++) {
        data.set(color ?? (i % 7 === 0 ? [255, 255, 255, 255] : i % 9 === 0 ? [0, 0, 0, 255] : [0, 120, 191, 255]), 4 * i)
      }
    }
  })
  const rgb = await centerRgb(frame(1280, 720))
  assert.deepEqual(rgb, { r: 0, g: 120, b: 191 })
  const [top] = UiServices.match(rgbToLab(rgb.r, rgb.g, rgb.b), 'PLA Matte Marine Blue')
  assert.equal(top.variant.id, marine.id)
  assert.deepEqual(await centerRgb(frame(5, 8, [255, 255, 255, 255])), { r: 255, g: 255, b: 255 })
  await assert.rejects(centerRgb(frame(3, 2, [0, 0, 0, 0])), /No visible/)
})

test('Foreground NFC re-enable, registration failure and callback errors settle without retaining a reader', async t => {
  const ability = new EntryAbility()
  ability.context.resourceManager = { async getRawFileContent(name) {
    return readFileSync(join(assets, name.replace(/^rfid\//, '')))
  } }
  t.after(() => { ability.onWindowStageDestroy(); ability.context.db?.close() })
  let change, reader, enabled = false, throws = true, removals = 0
  t.mock.method(nfcController, 'isNfcOpen', () => enabled)
  t.mock.method(nfcController, 'on', (_, cb) => { change = cb })
  t.mock.method(tag, 'on', (_, element, tech, cb) => {
    if (throws) throw Error('Registration denied')
    reader = cb
  })
  t.mock.method(tag, 'off', () => { removals++ })
  ability.onCreate({})
  await new Promise(resolve => ability.onWindowStageCreate({ loadContent: resolve }))
  ability.onForeground()
  const r = UiServices.actions
  const q = request(Eco.ANYCUBIC_ACE)
  assert.equal((await r.write(q)).status, WriteStatus.ReaderUnavailable)
  enabled = true
  change(nfcController.NfcState.STATE_ON)
  assert.equal((await r.write(q)).detail, 'Registration failed')
  throws = false
  const error = r.write(q)
  reader({ code: 1 })
  assert.equal((await error).status, WriteStatus.ReaderUnavailable)
  assert.equal(removals, 1)
  const off = r.inspect(Eco.ANYCUBIC_ACE)
  enabled = false
  change(1)
  assert.equal(await off, undefined)
  assert.equal(removals, 2)
  enabled = true
  change(nfcController.NfcState.STATE_ON)
  const ok = r.write(q)
  reader(null, tagInfo(new FakeNtagTagIo()))
  assert.equal((await ok).status, WriteStatus.Success)
  assert.equal(removals, 3)
})

test('An expired overwrite confirmation never authorizes a write', async t => {
  const { r } = await setup(t)
  const io = new FakeNtagTagIo(504)
  io.memory[17] = 42
  const q = request(Eco.ANYCUBIC_ACE)
  const first = await tap(r, r.write(q), io)
  assert.equal(first.status, WriteStatus.RequiresOverwriteConfirmation)
  const later = Date.now() + 61000
  t.mock.method(Date, 'now', () => later)
  assert.equal((await tap(r, r.write({ ...q, confirmedUid: first.uidHex }), io)).status, WriteStatus.Error)
  assert.deepEqual(io.writes, [])
})

test('Settings changes replace the entire reference and preserve all other preferences', async () => {
  const { cloneSettings } = await import('../../entry/src/main/ets/components/UiModels.ets')
  const base = Object.freeze(defaults())
  const next = cloneSettings(base, { selectedEcosystemId: Eco.ELEGOO, soundEnabled: false, hapticsEnabled: false })
  assert.notEqual(base, next)
  assert.deepEqual(next, { ...base, selectedEcosystemId: Eco.ELEGOO, soundEnabled: false, hapticsEnabled: false })
  assert.deepEqual(cloneSettings(next, { tagType: 'CUID', cuidAccessMode: 'ORIGINAL_878787' }),
    { ...next, tagType: 'CUID', cuidAccessMode: 'ORIGINAL_878787' })
})

test('Read-only Classic card in AMS mode releases IN_FLIGHT UID cleanly with zero ledger leak', async t => {
  const { r, ledger } = await setup(t)
  const readonlyIo = new FakeMifareTagIo('readonly')
  const failed = await tap(r, r.write(request(Eco.AMS_COMPATIBLE)), readonlyIo)
  assert.equal(failed.status, WriteStatus.Error)
  assert.deepEqual(await ledger.listSpools(), [])
  assert.deepEqual(await r.ledger(), [])
})

test('QIDI Box and Creality CFS work on MAD/NDEF Classic 1K cards without auth crash', async t => {
  for (const eco of [Eco.QIDI_BOX, Eco.CREALITY_CFS]) {
    const { r } = await setup(t)
    const io = new FakeMifareTagIo()
    // Configure Sector 0 with MAD key A0A1A2A3A4A5 and Sector 2 with NDEF key D3F7D3F7D3F7 + non-blank NDEF bytes
    io.blocks[3].set(bytes('A0A1A2A3A4A5'), 0)
    io.blocks[11].set(bytes('D3F7D3F7D3F7'), 0)
    io.blocks[8][0] = 0x03
    const ask = await tap(r, r.write(request(eco)), io)
    assert.equal(ask.status, WriteStatus.RequiresOverwriteConfirmation)
    const confirmed = await tap(r, r.write(request(eco, { confirmedUid: ask.uidHex })), io)
    assert.equal(confirmed.status, WriteStatus.Success, confirmed.detail)
  }
})

test('cancelTap cancels NFC wait while preserving Side 2 dual-tag session', async t => {
  const { r, ledger } = await setup(t)
  const first = new FakeMifareTagIo('FUID')
  const second = new FakeMifareTagIo('FUID')
  second.blocks[0].set(bytes('0102030404'))
  const q = request(Eco.AMS_COMPATIBLE, { dualTagCount: 2 })
  const one = await tap(r, r.write(q), first)
  assert.equal(one.status, WriteStatus.Success)

  const side2Req = { ...q, tagIndex: 2, previousUid: one.uidHex }
  const cancelledWait = r.write(side2Req)
  r.cancelTap()
  assert.equal((await cancelledWait).status, WriteStatus.Error)

  // Retry Side 2 on the same spool must still succeed!
  const two = await tap(r, r.write(side2Req), second)
  assert.equal(two.status, WriteStatus.Success, two.detail)
  assert.equal(two.record.spoolId, one.record.spoolId)
  assert.equal(two.record.tagCount, 2)
  assert.equal((await ledger.listSpools()).length, 1)
})

test('Expired overwrite confirmation clears active session so a new write starts cleanly', async t => {
  const { r } = await setup(t)
  const io = new FakeNtagTagIo(504)
  io.memory[17] = 42
  const q = request(Eco.ANYCUBIC_ACE)
  const ask = await tap(r, r.write(q), io)
  assert.equal(ask.status, WriteStatus.RequiresOverwriteConfirmation)
  const later = Date.now() + 61000
  const clockMock = t.mock.method(Date, 'now', () => later)
  assert.equal((await tap(r, r.write({ ...q, confirmedUid: ask.uidHex }), io)).status, WriteStatus.Error)
  clockMock.mock.restore()

  // Starting a completely fresh write on a blank tag must succeed immediately
  const fresh = new FakeNtagTagIo(504)
  const ok = await tap(r, r.write(request(Eco.ELEGOO)), fresh)
  assert.equal(ok.status, WriteStatus.Success, ok.detail)
})

test('Undersized NTAG, non-Type-2 NFC-A, and Classic card during NTAG write return UnsupportedChipForProtocol', async t => {
  const { r } = await setup(t)
  const ultralight48 = new FakeNtagTagIo(48)
  for (const eco of [Eco.ANYCUBIC_ACE, Eco.ELEGOO, Eco.TIGER_TAG, Eco.OPEN_TAG_3D]) {
    const out = await tap(r, r.write(request(eco)), ultralight48)
    assert.equal(out.status, WriteStatus.UnsupportedChip, eco)
    assert.deepEqual(ultralight48.writes, [])
  }

  // Non-Type-2 NFC-A (SAK=0x20 IsoDep / DESFire)
  const writeIsoDep = r.write(request(Eco.ANYCUBIC_ACE))
  r.onTagDiscovered({ uid: [1, 2, 3, 4], technology: [tag.NFC_A], a: { getSak: () => 0x20, getAtqa: () => [0x44, 0x03] } })
  assert.equal((await writeIsoDep).status, WriteStatus.UnsupportedChip)

  // Classic SAK=8 on a NoClassic phone while writing NTAG protocol returns UnsupportedChipForProtocol (not NoClassic)
  const writeAceWithClassic = r.write(request(Eco.ANYCUBIC_ACE))
  r.onTagDiscovered({ uid: [1, 2, 3, 4], technology: [tag.NFC_A], a: { getSak: () => 8, getAtqa: () => [4, 0] } })
  assert.equal((await writeAceWithClassic).status, WriteStatus.UnsupportedChip)
  assert.equal(r.hardware(), HardwareState.NoClassic)
})

test('Corrupt verified journal does not crash open(), and lazy retry reconciles ledger without restart', async t => {
  const context = { resourceManager: { async getRawFileContent(name) {
    return readFileSync(join(assets, name.replace(/^rfid\//, '')))
  } } }
  const r = await SpoolSnapTapRuntime.open(context)
  t.after(() => context.db.close())
  context.db.exec("CREATE TRIGGER fail_tag BEFORE INSERT ON tag_allocations BEGIN SELECT RAISE(ABORT, 'full'); END")
  const io = new FakeNtagTagIo()
  const out = await tap(r, r.write(request(Eco.ANYCUBIC_ACE)), io)
  assert.equal(out.status, WriteStatus.WrittenLedgerFailed)

  // Drop trigger and reconcile lazily in-process via ledger() without restarting the app
  context.db.exec('DROP TRIGGER fail_tag')
  const rows = await r.ledger()
  assert.equal(rows.length, 1)
  assert.equal(rows[0].tagCount, 1)
  assert.equal(rows[0].accessMode, '')

  // Corrupt pending journal JSON must not crash open()
  context.stores.get('spool_pending_writes').set('verified', '{broken json')
  const reopened = await SpoolSnapTapRuntime.open(context)
  assert.equal((await reopened.ledger()).length, 1)
})
