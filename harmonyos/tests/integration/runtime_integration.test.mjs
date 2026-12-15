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
  t.after(() => { r.pauseForBackground(); r.unbind() })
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
    await r.abandonSession(r.session.sessionId)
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
  await r.cancelInspector(r.session.tapEpoch)
  assert.equal(await inspect, undefined)
  const write = r.write(request(Eco.AMS_COMPATIBLE))
  await r.cancelTap(r.session.operationId, r.session.tapEpoch)
  r.onTagDiscovered(tagInfo(io))
  assert.equal((await write).status, WriteStatus.Error)
  assert.deepEqual(io.writes, [])
  const first = await tap(r, r.write(request(Eco.AMS_COMPATIBLE, { dualTagCount: 2 })), io)
  const next = r.write(request(Eco.AMS_COMPATIBLE, { tagIndex: 2, dualTagCount: 2, previousUid: first.uidHex }))
  await r.cancelTap(r.session.operationId, r.session.tapEpoch)
  await r.abandonSession(r.session.sessionId)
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
  await r.abandonSession(r.session.sessionId)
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
  assert.equal(r.session.phase, 'SafetyStopped')
  assert.equal(await r.abandonSession(r.session.sessionId), true)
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
  context.db.exec("CREATE TRIGGER fail_tag BEFORE INSERT ON tag_allocations WHEN NEW.state='WRITTEN' BEGIN SELECT RAISE(ABORT, 'full'); END")
  const io = new FakeNtagTagIo()
  const out = await tap(r, r.write(request(Eco.ANYCUBIC_ACE)), io)
  assert.equal(out.status, WriteStatus.WrittenLedgerFailed)
  assert.equal(await r.inspect(Eco.ANYCUBIC_ACE), undefined)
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
  await r.cancelTap(r.session.operationId, r.session.tapEpoch)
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
  context.db.exec("CREATE TRIGGER fail_tag BEFORE INSERT ON tag_allocations WHEN NEW.state='WRITTEN' BEGIN SELECT RAISE(ABORT, 'full'); END")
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

function restartContext(t) {
  const context = { resourceManager: { async getRawFileContent(name) {
    return readFileSync(join(assets, name.replace(/^rfid\//, '')))
  } } }
  t.after(() => context.db?.close())
  return context
}

function barrier(t, target, method, predicate = () => true) {
  const reached = Promise.withResolvers()
  const proceed = Promise.withResolvers()
  const original = target[method].bind(target)
  t.mock.method(target, method, async (...args) => {
    const result = await original(...args)
    if (predicate(...args)) {
      reached.resolve()
      await proceed.promise
    }
    return result
  })
  return { reached: reached.promise, release: proceed.resolve }
}

for (const method of ['reserveSpoolAtomic', 'markProgress']) {
  for (const intent of ['cancel', 'background']) {
    test(intent + ' while awaiting ' + method + ' revokes RF and holds ownership until cleanup', async t => {
      const { r, ledger } = await setup(t)
      const gate = barrier(t, ledger, method)
      const io = new FakeMifareTagIo('FUID')
      const q = request(Eco.AMS_COMPATIBLE, { sourceTab: 2 })
      const result = r.write(q)
      const { operationId, tapEpoch } = r.session
      q.customWeightG = 5
      q.settings.tagType = 'CUID'
      assert.equal(r.session.params.spoolWeightG, 500)
      assert.equal(r.session.params.tagType, 'FUID')
      assert.equal(r.session.ownerTab, 2)
      assert.equal(r.session.phase, 'WaitingForTag')
      r.onTagDiscovered(tagInfo(io))
      assert.equal(r.session.phase, 'Preparing')
      assert.equal(r.pending, undefined)
      await gate.reached
      const cancel = intent === 'cancel' ? r.cancelTap(operationId, tapEpoch) : r.pauseForBackground()
      assert.ok(r.session.tapEpoch > tapEpoch)
      assert.equal(await r.inspect(Eco.AMS_COMPATIBLE), undefined)
      assert.equal((await r.write(q)).detail, 'Busy')
      gate.release()
      await cancel
      assert.equal((await result).status, WriteStatus.Error)
      assert.deepEqual(io.writes, [])
      assert.equal(r.session.readerOwner, undefined)
      assert.equal(io.connected, false)
      if (method === 'reserveSpoolAtomic') assert.deepEqual(await ledger.listSpools(), [])
      else {
        assert.equal(r.session.phase, 'SafetyStopped')
        r.resumeForeground()
        assert.ok(await r.abandonSession(r.session.sessionId))
        assert.equal((await ledger.listSpools())[0].allocations[0].state, 'IN_FLIGHT')
      }
    })
  }
}

test('CUID unlock is guarded by durable IN_FLIGHT and the last synchronous RF permit', async t => {
  const { r, ledger } = await setup(t, cuidSettings)
  const io = new FakeMifareTagIo()
  await tap(r, r.write(cuidRequest()), io)
  const ask = await tap(r, r.write(cuidRequest()), io)
  const staleEpoch = r.session.tapEpoch
  const id = r.session.operationId
  const gate = barrier(t, ledger, 'markProgress')
  io.writes = []
  const pending = r.write(cuidRequest({ confirmedUid: ask.uidHex }))
  await r.cancelTap(id, staleEpoch)
  assert.equal(r.session.operationId, id)
  assert.equal(r.session.phase, 'WaitingForTag')
  r.onTagDiscovered(tagInfo(io))
  await gate.reached
  assert.deepEqual(io.writes, [])
  r.pauseForBackground()
  gate.release()
  assert.equal((await pending).status, WriteStatus.Error)
  assert.deepEqual(io.writes, [])
})

test('process loss after first mutation without receipt isolates the UID, even after acknowledgement', async t => {
  const context = restartContext(t)
  const r = await SpoolSnapTapRuntime.open(context)
  const io = new FakeMifareTagIo('FUID')
  const gate = barrier(t, io, 'writeSingleBlock')
  const q = request(Eco.AMS_COMPATIBLE)
  const pending = tap(r, r.write(q), io)
  await gate.reached
  assert.equal(r.session.phase, 'CommittingRf')
  assert.equal(r.session.canLeaveTab, false)
  assert.equal(r.session.canDismissHost, false)
  assert.equal(r.session.canEdit, false)
  await r.cancelTap(r.session.operationId, r.session.tapEpoch)
  assert.equal(io.writes.length, 1)
  // Fork the durable state at the crash boundary; the old RF task cannot touch this copy.
  const { DatabaseSync } = await import('node:sqlite')
  const restart = restartContext(t)
  restart.db = new DatabaseSync(':memory:')
  for (const { sql } of context.db.prepare("SELECT sql FROM sqlite_master WHERE type='table'").all()) {
    restart.db.exec(sql)
  }
  for (const name of ['spool_records', 'spool_details', 'tag_allocations', 'write_sessions']) {
    for (const row of context.db.prepare('SELECT * FROM ' + name).all()) {
      const values = Object.values(row)
      restart.db.prepare('INSERT INTO ' + name + ' VALUES (' + values.map(() => '?').join(',') + ')').run(...values)
    }
  }
  assert.equal(context.stores.get('spool_pending_writes').has('verified'), false)
  gate.release()
  assert.equal((await pending).status, WriteStatus.Success)
  const recovered = await SpoolSnapTapRuntime.open(restart)
  assert.equal(recovered.session.phase, 'SafetyStopped')
  assert.equal((await recovered.write(q)).status, WriteStatus.Error)
  const [item] = await recovered.ledger()
  assert.match(item.pendingUids, /IN_FLIGHT/)
  assert.ok(await recovered.abandonSession(recovered.session.sessionId))
  assert.equal(recovered.session.phase, 'Idle')
  assert.equal(await recovered.markEmpty(item.spoolId), false)
  assert.match((await recovered.ledger())[0].pendingUids, /IN_FLIGHT/)
})

for (const eco of [Eco.AMS_COMPATIBLE, Eco.CREALITY_CFS]) {
  test(eco + ' restarts after side 1 journal deletion and continues frozen side 2', async t => {
    const context = restartContext(t)
    const r = await SpoolSnapTapRuntime.open(context)
    const first = new FakeMifareTagIo('FUID')
    const q = request(eco, { dualTagCount: 2, sourceTab: 3, targetSpoolId: 'original' })
    const one = await tap(r, r.write(q), first)
    assert.equal(one.status, WriteStatus.Success)
    assert.equal(context.stores.get('spool_pending_writes').has('verified'), false)
    const saved = context.db.prepare('SELECT payload FROM write_sessions').get().payload
    assert.doesNotMatch(saved, /rawBytes|data48|TagInfo|firmwareDump/)
    assert.equal(JSON.parse(saved).phase, 'AwaitingSideTwo')
    const next = await SpoolSnapTapRuntime.open(context)
    assert.equal(next.session.phase, 'AwaitingSideTwo')
    assert.equal(next.session.firstUid, one.uidHex)
    assert.equal(next.session.completedSides, 1)
    assert.equal(next.session.ownerTab, 3)
    assert.equal(await next.inspect(eco), undefined)
    assert.equal((await next.write(q)).status, WriteStatus.Error)
    const second = new FakeMifareTagIo('FUID')
    second.blocks[0].set(bytes('0102030404'))
    const two = await tap(next, next.write({ ...q, previousUid: one.uidHex, tagIndex: 2 }), second)
    assert.equal(two.status, WriteStatus.Success)
    assert.equal(two.record.spoolId, one.record.spoolId)
    assert.equal(two.record.tagCount, 2)
    assert.equal(next.session.phase, 'Completed')
    if (eco === Eco.CREALITY_CFS) assert.deepEqual(first.blocks.slice(4, 7), second.blocks.slice(4, 7))
    const final = await SpoolSnapTapRuntime.open(context)
    assert.equal(final.session.phase, 'Idle')
    assert.equal((await final.ledger()).length, 1)
  })
}

test('side 2 tear takes precedence over side 1 and resumes only that FUID after restart', async t => {
  const context = restartContext(t)
  const r = await SpoolSnapTapRuntime.open(context)
  const q = request(Eco.AMS_COMPATIBLE, { dualTagCount: 2 })
  const one = await tap(r, r.write(q), new FakeMifareTagIo('FUID'))
  const second = new FakeMifareTagIo('FUID')
  second.uidTear = true
  const side2 = { ...q, previousUid: one.uidHex, tagIndex: 2 }
  assert.equal((await tap(r, r.write(side2), second)).status, 'PendingReTapFinish')
  const reopened = await SpoolSnapTapRuntime.open(context)
  assert.equal(reopened.session.phase, 'AwaitingRetapSameTag')
  assert.equal(reopened.session.firstUid, one.uidHex)
  const other = new FakeMifareTagIo('FUID')
  assert.equal((await tap(reopened, reopened.write(side2), other)).status, WriteStatus.Error)
  assert.deepEqual(other.writes, [])
  assert.equal((await tap(reopened, reopened.write(side2), second)).status, WriteStatus.Success)
  assert.equal(second.writes.filter(i => i === 0).length, 1)
  const [row] = await reopened.ledger()
  assert.equal(row.spoolId, one.record.spoolId)
  assert.equal(row.tagCount, 2)
})

test('concurrent callers cannot steal pending, re-register, duplicate a receipt or erase a new one', async t => {
  const context = restartContext(t)
  const r = await SpoolSnapTapRuntime.open(context)
  const registrations = []
  r.setReader((enabled, token) => registrations.push([enabled, token.tapEpoch]))
  const gate = barrier(t, r.repository, 'markTagWritten')
  const io = new FakeMifareTagIo('FUID')
  const q = request(Eco.AMS_COMPATIBLE)
  const write = r.write(q)
  const epoch = r.session.tapEpoch
  const pending = r.pending
  assert.equal((await r.write(q)).detail, 'Busy')
  assert.equal(await r.inspect(Eco.AMS_COMPATIBLE), undefined)
  assert.equal((await r.manage(TagAction.Backup, {}, q.settings)).status, WriteStatus.Error)
  for (const host of ['inline', 'sheet', 'hoverLower', 'sheet']) r.present(host)
  assert.equal(r.session.tapEpoch, epoch)
  assert.equal(r.pending, pending)
  r.onTagDiscovered(tagInfo(io))
  r.onTagDiscovered(tagInfo(io))
  await gate.reached
  const reads = [r.ledger(), r.ledger()]
  assert.equal(r.session.phase, 'ReconcilingLedger')
  assert.equal((await r.write(q)).detail, 'Busy')
  const journal = context.stores.get('spool_pending_writes')
  assert.ok(journal.has('verified'))
  gate.release()
  assert.equal((await write).status, WriteStatus.Success)
  for (const rows of await Promise.all(reads)) assert.equal(rows[0].tagCount, 1)
  assert.equal(r.repository.markTagWritten.mock.callCount(), 1)
  assert.equal(journal.has('verified'), false)
  assert.equal(io.writes.filter(i => i === 0).length, 1)
  assert.deepEqual(registrations, [[true, epoch], [false, epoch]])
  assert.equal(r.pending, undefined)
})

test('reader off failure blocks registration until cleanup succeeds, stale callbacks stay revoked', async t => {
  const ability = new EntryAbility()
  ability.context = Object.assign(ability.context, restartContext(t))
  t.after(() => { ability.onWindowStageDestroy(); ability.context.db?.close() })
  let fail = true
  const listeners = []
  t.mock.method(tag, 'on', (_, e, tech, cb) => listeners.push(cb))
  t.mock.method(tag, 'off', () => { if (fail) throw Error('unavailable') })
  ability.onCreate({})
  await new Promise(resolve => ability.onWindowStageCreate({ loadContent: resolve }))
  ability.onForeground()
  const r = UiServices.actions
  const q = request(Eco.ANYCUBIC_ACE)
  const wait = r.write(q)
  await r.cancelTap(r.session.operationId, r.session.tapEpoch)
  await wait
  assert.equal(ability.readerCleanupPending, true)
  assert.equal((await r.write(q)).status, WriteStatus.ReaderUnavailable)
  assert.equal(listeners.length, 1)
  fail = false
  const ok = r.write(q)
  assert.equal(listeners.length, 2)
  const old = new FakeNtagTagIo()
  listeners[0](null, tagInfo(old))
  listeners[1](null, tagInfo(new FakeNtagTagIo()))
  assert.equal((await ok).status, WriteStatus.Success)
  assert.deepEqual(old.writes, [])
  assert.equal(ability.readerCleanupPending, false)
})

test('schema upgrade preserves old ledger rows and quarantines orphan IN_FLIGHT until acknowledged', async t => {
  const context = restartContext(t)
  const r = await SpoolSnapTapRuntime.open(context)
  const q = request(Eco.AMS_COMPATIBLE)
  const first = await tap(r, r.write(q), new FakeMifareTagIo('FUID'))
  const plan = await r.allocator.planAndReserveSpool(marine, 1)
  await r.allocator.markProgress(plan.spoolId, 1, 'IN_FLIGHT')
  context.db.exec('DROP TABLE write_sessions')
  const restored = await SpoolSnapTapRuntime.open(context)
  assert.equal(restored.session.phase, 'SafetyStopped')
  assert.equal(await restored.inspect(Eco.AMS_COMPATIBLE), undefined)
  assert.equal((await restored.ledger()).find(row => row.spoolId === first.record.spoolId).tagCount, 1)
  assert.ok(await restored.abandonSession(restored.session.sessionId))
  const reopened = await SpoolSnapTapRuntime.open(context)
  assert.equal(reopened.session.phase, 'Idle')
  assert.equal(await reopened.markEmpty(plan.spoolId), false)
  assert.match((await reopened.ledger()).find(row => row.spoolId === plan.spoolId).pendingUids, /IN_FLIGHT/)
})

test('after the side-1 transaction but before receipt deletion restart replays storage only', async t => {
  const context = restartContext(t)
  const r = await SpoolSnapTapRuntime.open(context)
  const first = new FakeMifareTagIo('FUID')
  const q = request(Eco.AMS_COMPATIBLE, { dualTagCount: 2 })
  t.mock.method(r.journal, 'delete', async () => { throw Error('Simulated termination') })
  assert.equal((await tap(r, r.write(q), first)).status, WriteStatus.WrittenLedgerFailed)
  assert.equal(JSON.parse(context.db.prepare('SELECT payload FROM write_sessions').get().payload).phase,'AwaitingSideTwo')
  assert.ok(context.stores.get('spool_pending_writes').has('verified'))
  const restored = await SpoolSnapTapRuntime.open(context)
  assert.equal(restored.session.phase, 'AwaitingSideTwo')
  assert.equal(restored.session.firstUid, hex(first.uid))
  assert.equal(context.stores.get('spool_pending_writes').has('verified'), false)
  assert.equal(first.writes.filter(i => i === 0).length, 1)
  assert.equal((await restored.ledger())[0].tagCount,1)
})

test('a changed journal operation is isolated and cannot be deleted by concurrent ledger reads', async t => {
  const context = restartContext(t)
  const r = await SpoolSnapTapRuntime.open(context)
  const journal = context.stores.get('spool_pending_writes')
  const gate = barrier(t, r.repository, 'markTagWritten')
  const pending = tap(r, r.write(request(Eco.AMS_COMPATIBLE)), new FakeMifareTagIo('FUID'))
  await gate.reached
  const forged = JSON.parse(journal.get('verified'))
  forged.operationId += '-different'
  journal.set('verified', JSON.stringify(forged))
  gate.release()
  assert.equal((await pending).status,WriteStatus.WrittenLedgerFailed)
  assert.equal(r.session.phase,'SafetyStopped')
  await Promise.all([r.ledger(),r.ledger()])
  const restored = await SpoolSnapTapRuntime.open(context)
  assert.equal(restored.session.phase,'SafetyStopped')
  assert.equal(await restored.inspect(Eco.AMS_COMPATIBLE),undefined)
  assert.equal(journal.get('verified'),JSON.stringify(forged))
})

test('non-AMS overwrite confirmation survives restart, pause and reparenting with the original digest', async t => {
  const context = restartContext(t)
  const r = await SpoolSnapTapRuntime.open(context)
  const io = new FakeNtagTagIo(504)
  io.memory[17] = 42
  const q = request(Eco.ANYCUBIC_ACE)
  const ask = await tap(r, r.write(q), io)
  const restored = await SpoolSnapTapRuntime.open(context)
  assert.equal(restored.session.phase,'ConfirmOverwrite')
  const confirmed = {...q,confirmedUid:ask.uidHex}
  const wait = restored.write(confirmed)
  restored.present('hoverLower')
  restored.pauseForBackground()
  const epoch = restored.session.tapEpoch
  restored.pauseForBackground()
  assert.equal(restored.session.tapEpoch,epoch)
  assert.equal((await wait).status,WriteStatus.Error)
  assert.equal(restored.session.phase,'ConfirmOverwrite')
  restored.resumeForeground()
  io.memory[90] ^= 1
  assert.equal((await tap(restored,restored.write(confirmed),io)).status,WriteStatus.Error)
  assert.deepEqual(io.writes,[])
  io.memory[90] ^= 1
  assert.equal((await tap(restored,restored.write(confirmed),io)).status,WriteStatus.Success)
})

test('a session insert error rolls back the whole reservation, not just the session row', async t => {
  const context = restartContext(t)
  const r = await SpoolSnapTapRuntime.open(context)
  context.db.exec("CREATE TRIGGER reject_session BEFORE INSERT ON write_sessions BEGIN SELECT RAISE(ABORT, 'full'); END")
  const io = new FakeMifareTagIo()
  assert.equal((await tap(r,r.write(request(Eco.AMS_COMPATIBLE)),io)).status,WriteStatus.Error)
  assert.deepEqual(io.writes,[])
  assert.deepEqual(await r.repository.listSpools(),[])
})

for (const eco of [Eco.AMS_COMPATIBLE, Eco.CREALITY_CFS, Eco.ANYCUBIC_ACE, Eco.OPEN_PRINT_TAG]) {
  test(eco + ' cancels after persistence in the last driver await immediately before RF', async t => {
    const { HarmonySession } = await import('../../entry/src/main/ets/nfc/io/HarmonySession.ets')
    const { r, ledger } = await setup(t)
    const reached = Promise.withResolvers()
    const proceed = Promise.withResolvers()
    const original = HarmonySession.prototype.prepareMutation
    t.mock.method(HarmonySession.prototype,'prepareMutation',async function () {
      await original.call(this)
      reached.resolve()
      await proceed.promise
    })
    const io = eco === Eco.OPEN_PRINT_TAG ? new FakeNfcVTagIo() :
      eco === Eco.ANYCUBIC_ACE ? new FakeNtagTagIo(504) : new FakeMifareTagIo()
    const operation = tap(r,r.write(request(eco)),io)
    await reached.promise
    assert.equal(r.session.phase,'Preparing')
    assert.equal((await ledger.listSpools())[0].allocations[0].state,'IN_FLIGHT')
    const drained = r.cancelTap(r.session.operationId,r.session.tapEpoch)
    proceed.resolve()
    await drained
    assert.equal((await operation).status,WriteStatus.Error)
    assert.deepEqual(io.writes,[])
    assert.equal(r.session.phase,'SafetyStopped')
  })
}

import { canAllocate, writeDraftFor, writeSettingsFor } from '../../entry/src/main/ets/components/UiModels.ets'
import { catalogPresentation } from '../../entry/src/main/ets/app/WriteSession.ets'

test('catalog fold handoff keeps the same waiting reader and reserved second side even at zero new capacity', async t => {
  const {r,ledger} = await setup(t)
  r.present(catalogPresentation(true,false,false,false))
  assert.equal((await ledger.listSpools()).length,0)
  const query = request(Eco.AMS_COMPATIBLE,{sourceTab:1,dualTagCount:2})
  const waiting = r.write(query)
  const token = [r.session.sessionId,r.session.tapEpoch,r.session.operationId]
  for (const [split,hover] of [[false,false],[false,true],[true,false]]) {
    r.present(catalogPresentation(split,hover,r.session.isActive,false))
    assert.deepEqual([r.session.sessionId,r.session.tapEpoch,r.session.operationId],token)
    assert.equal(r.session.ownerTab,1)
    assert.equal(r.session.canSwitchSelection,false)
  }
  const first = await tap(r,waiting,new FakeMifareTagIo())
  assert.equal(first.status,WriteStatus.Success)
  const empty = {maxNewDualTagSpools:0,maxNewSingleTagSpools:0}
  assert.ok(!canAllocate(Eco.AMS_COMPATIBLE,marine,2,empty,false))
  assert.ok(canAllocate(Eco.AMS_COMPATIBLE,marine,2,empty,r.session.isActive))
  r.present('sheet')
  assert.equal(r.session.firstUid,first.uidHex)
  assert.equal(r.session.completedSides,1)
  assert.ok(!canAllocate(Eco.SNAPMAKER_U1,marine,1,undefined,false))
  const single = {...empty,maxNewSingleTagSpools:1}
  assert.ok(canAllocate(Eco.AMS_COMPATIBLE,marine,1,single,false))
  assert.ok(!canAllocate(Eco.AMS_COMPATIBLE,marine,2,single,false))
})

test('ledger Write Again opens a fresh owner-3 session using the record, preserving global settings', async t => {
  const {r} = await setup(t)
  const original = Object.freeze(r.settings())
  const record = {protocolId:Eco.OPEN_PRINT_TAG,spoolId:'source',spoolWeightG:750,remainingWeightG:213}
  const settings = writeSettingsFor(original,record)
  const draft = writeDraftFor(marine,settings.selectedEcosystemId,record)
  const q = request(record.protocolId,{sourceTab:3,settings,customWeightG:draft.weight,
    remainingWeightG:draft.remaining,targetSpoolId:draft.targetSpoolId,dualTagCount:draft.count})
  const writing = r.write(q)
  assert.equal(r.session.params.targetSpoolId,'source')
  assert.equal(r.session.ownerTab,3)
  assert.equal(r.session.params.spoolWeightG,750)
  assert.equal(r.session.params.ecosystemId,Eco.OPEN_PRINT_TAG)
  assert.equal((await tap(r,writing,new FakeNfcVTagIo())).status,WriteStatus.Success)
  const [row] = await r.ledger()
  assert.notEqual(row.spoolId,'source')
  assert.equal(row.protocolId,record.protocolId)
  assert.equal(row.spoolWeightG,750)
  assert.equal(row.remainingWeightG,213)
  assert.deepEqual(r.settings(),original)
})

import { canSubmitPhase, writeBlock } from '../../entry/src/main/ets/components/StudioPresentation.ets'
import { displaySettings, persistSettings } from '../../entry/src/main/ets/components/UiModels.ets'

test('workbench preserves the held allocation and first UID across inline, hover and modal transitions', async t => {
  const {r} = await setup(t)
  const q = request(Eco.AMS_COMPATIBLE,{dualTagCount:2,sourceTab:1})
  const first = await tap(r,r.write(q),new FakeMifareTagIo('FUID'))
  assert.equal(first.status,WriteStatus.Success)
  const {sessionId,operationId} = r.session
  for (const host of ['inline','hoverLower','sheet','inline']) {
    r.present(host)
    assert.equal(r.session.sessionId,sessionId)
    assert.equal(r.session.operationId,operationId)
    assert.equal(r.session.firstUid,first.uidHex)
    assert.equal(r.session.phase,'AwaitingSideTwo')
    assert.equal(r.session.canSwitchSelection,false)
    assert.equal(canSubmitPhase(r.session.phase,r.session.overwriteUid),true)
    assert.equal(writeBlock(q.settings,r.hardware(),marine,{maxNewSingleTagSpools:0,maxNewDualTagSpools:0},2,true),'none')
  }
  const second = new FakeMifareTagIo('FUID')
  second.blocks[0].set(bytes('0102030404'))
  const result = await tap(r,r.write({...q,tagIndex:2,previousUid:first.uidHex}),second)
  assert.equal(result.status,WriteStatus.Success)
  assert.equal(result.record.spoolId,first.record.spoolId)
  assert.equal(result.record.tagCount,2)
  assert.equal(canSubmitPhase(r.session.phase,r.session.overwriteUid),false)
})

test('settings edits keep stored historical full lock until an explicit supported media choice', async t => {
  const old = {...defaults(),tagType:'CUID',cuidAccessMode:'FULL_LOCK_07878F'}
  const store = new InMemorySettingsStore(old)
  const r = new SpoolSnapTapRuntime(new InMemorySpoolLedger(),store,new NfcReaderBridge(),catalog,dumps)
  await r.initialize()
  t.after(()=>r.pauseForBackground())
  const settings = await displaySettings(r.settings(),store)
  assert.deepEqual(settings,old)
  assert.equal(writeBlock(settings,HardwareState.Ready,marine,undefined,1,false),'legacy')
  await persistSettings({...settings,soundEnabled:false},r,store)
  assert.deepEqual(await store.getSettings(),{...old,soundEnabled:false})
  await persistSettings({...settings,cuidAccessMode:'ORIGINAL_878787'},r,store)
  assert.equal((await store.getSettings()).cuidAccessMode,'ORIGINAL_878787')
  assert.equal(r.settings().cuidAccessMode,'ORIGINAL_878787')
})
