// SPDX-License-Identifier: GPL-3.0-or-later
import assert from 'node:assert/strict'
import { readFileSync, readdirSync } from 'node:fs'
import { join } from 'node:path'
import { fileURLToPath } from 'node:url'
import { test } from 'node:test'
import { assets, catalog } from '../domain/fixtures.mjs'
import { tag, nfcController, hilog } from '../domain/stage-kits.mjs'
import { FakeMifareTagIo, FakeNtagTagIo, FakeNfcVTagIo, u1Fixture } from '../nfc/fakes.mjs'
import { SpoolSnapTapRuntime } from '../../entry/src/main/ets/app/SpoolSnapTapRuntime.ets'
import { PrinterEcosystem as Eco, HardwareState, LiveInspectEventKind, ManagePhase, TagAction,
  VariantMatchCertainty, WriteStatus, UiServices, defaults, isProtocolVariantSupported,
  recentBackups } from '../../entry/src/main/ets/components/UiModels.ets'
import { UnifiedDecodedTag as Decoded } from '../../entry/src/main/ets/nfc/MultiProtocolModels.ets'
import { AccessBitMode, AccessBits } from '../../entry/src/main/ets/nfc/protocols/ams/AccessBitMode.ets'
import { BambuTagParser } from '../../entry/src/main/ets/nfc/protocols/ams/BambuTagParser.ets'
import { CuidWipeEngine } from '../../entry/src/main/ets/nfc/protocols/ams/CuidWipeEngine.ets'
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
  assert.equal(recovery.canWipeCuid, true)
  const restored = await tap(r, r.manage(TagAction.Restore, recovery, settings), io)
  assert.equal(restored.status, WriteStatus.Success, restored.detail)
  assert.equal(hex(io.blocks[3].slice(6, 9)), acl)
  const again = await tap(r, r.inspect(Eco.AMS_COMPATIBLE), io)
  const oldUid = again.uidHex
  const wiped = await tap(r, r.manage(TagAction.Wipe, again, settings), io)
  assert.equal(wiped.status, WriteStatus.Success, wiped.detail)
  assert.equal(hex(io.uid), wiped.uidHex)
  assert.notEqual(hex(io.uid), oldUid)
  assert.notEqual(hex(io.uid), '11223344')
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
  const backupStore = context.stores.get('spool_tag_backups')
  const keys = Array.from(backupStore.keys())
  assert.equal(keys.length, 1)
  assert.ok(keys[0].startsWith(Eco.OPEN_PRINT_TAG + '-' + d.uidHex + '-'))
  assert.equal(backupStore.get(keys[0]), backup.backup)
  assert.deepEqual(await r.listBackups(), [backup.backup])
  const backup2 = await r.manage(TagAction.Backup, d, q.settings)
  assert.equal(backupStore.size, 2)
  assert.equal((await r.listBackups()).length, 2)
  assert.ok(backup2.backup)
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
        data.set(color ?? (i % 7 === 0 ? [255, 255, 255, 255] : i % 9 === 0 ? [0, 0, 0, 255] : [191, 120, 0, 255]), 4 * i)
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

function createEventWaiter() {
  const events = []
  const waiters = []
  const listener = e => {
    events.push(e)
    for (let i = waiters.length - 1; i >= 0; i--) {
      if (waiters[i].pred(e)) {
        const w = waiters.splice(i, 1)[0]
        w.resolve(e)
      }
    }
  }
  const waitFor = (pred, fromIndex = events.length) => {
    for (let i = fromIndex; i < events.length; i++) {
      if (pred(events[i])) return Promise.resolve(events[i])
    }
    return new Promise(resolve => waiters.push({ pred, resolve }))
  }
  return { events, listener, waitFor }
}

function flushMicrotasks(n = 8) {
  let p = Promise.resolve()
  for (let i = 0; i < n; i++) p = p.then(() => {})
  return p
}

function noClassicCardInfo(uid = [0xAA, 0xBB, 0xCC, 0xDD]) {
  return {
    uid,
    technology: [tag.NFC_A],
    a: { getSak: () => 8, getAtqa: () => [4, 0] }
  }
}

async function createStageAbility(t, overrides = {}) {
  const ability = new EntryAbility()
  const context = ability.context
  context.resourceManager = overrides.resourceManager ?? {
    async getRawFileContent(name) {
      return readFileSync(join(assets, name.replace(/^rfid\//, '')))
    }
  }
  t.after(() => { context.db?.close(); delete globalThis.AppStorage })
  globalThis.AppStorage = { setOrCreate() {} }
  let reader = null
  let onCount = 0
  let offCount = 0
  let nfcStateCb = null
  t.mock.method(tag, 'on', (_, element, tech, listener) => {
    onCount++
    reader = listener
  })
  t.mock.method(tag, 'off', () => {
    offCount++
    if (overrides.offImpl) overrides.offImpl()
    reader = null
  })
  t.mock.method(nfcController, 'on', (type, cb) => {
    if (type === 'nfcStateChange') nfcStateCb = cb
  })
  t.mock.method(nfcController, 'off', () => { nfcStateCb = null })
  ability.onCreate({})
  await new Promise(resolve => ability.onWindowStageCreate({ loadContent: resolve }))
  ability.onForeground()
  return {
    ability,
    context,
    get reader() { return reader },
    get onCount() { return onCount },
    get offCount() { return offCount },
    fireNfcState(state) { nfcStateCb?.(state) }
  }
}

test('EntryAbility stopReader treats 3100203 as already unregistered and never deadlocks reader', async t => {
  let nfcOpen = true
  t.mock.method(nfcController, 'isNfcOpen', () => nfcOpen)
  let throw3100203 = true
  const stage = await createStageAbility(t, {
    offImpl() {
      if (throw3100203) throw Object.assign(new Error('Not registered'), { code: 3100203 })
    }
  })
  const r = UiServices.actions
  const w = createEventWaiter()
  assert.ok(r.startLiveInspect(Eco.OPEN_SPOOL, w.listener) > 0)
  assert.equal(stage.onCount, 1)

  // OS revokes readerMode on NFC off -> tag.off throws 3100203.
  nfcOpen = false
  stage.fireNfcState(nfcController.NfcState.STATE_OFF)
  assert.equal(w.events.at(-1).kind, LiveInspectEventKind.Stopped)
  assert.equal(w.events.at(-1).errorCode, 'NFC off')

  // Turning NFC back ON must re-arm immediately without 'Reader cleanup pending' deadlock!
  nfcOpen = true
  stage.fireNfcState(nfcController.NfcState.STATE_ON)
  assert.equal(stage.onCount, 2)
  assert.equal(w.events.at(-1).kind, LiveInspectEventKind.Armed)

  // Verify tag reads cleanly after recovery.
  const ntag = new FakeNtagTagIo(504)
  assert.equal((await tap(r, r.write(request(Eco.OPEN_SPOOL)), ntag)).status, WriteStatus.Success)
  const decodedPromise = w.waitFor(e => e.kind === LiveInspectEventKind.Decoded)
  stage.reader(null, tagInfo(ntag))
  const decodedEvt = await decodedPromise
  assert.equal(decodedEvt.tag.uidHex, hex(ntag.uid))
})

test('P0: CUID confirmed overwrite on read-only Block 0 FUID reclaims catalog UID without SafetyStopped', async t => {
  const { r, ledger } = await setup(t)
  const fuid = new FakeMifareTagIo('FUID')
  const written = await tap(r, r.write(request(Eco.AMS_COMPATIBLE)), fuid)
  assert.equal(written.status, WriteStatus.Success)
  const capBefore = (await r.capacities()).get(marine.id).freeDumps

  // Now attempt to overwrite that fused FUID in CUID mode.
  const cuidSettings = { ...defaults(), tagType: 'CUID', cuidAccessMode: 'REUSABLE_8F0787' }
  const q = request(Eco.AMS_COMPATIBLE, { settings: cuidSettings })
  const ask = await tap(r, r.write(q), fuid)
  assert.equal(ask.status, WriteStatus.RequiresOverwriteConfirmation)
  assert.equal(r.session.phase, 'ConfirmOverwrite')

  const aborted = await tap(r, r.write({ ...q, confirmedUid: ask.uidHex }), fuid)
  assert.equal(aborted.status, WriteStatus.ReadOnlyBlock0AbortedSafely)
  assert.equal(aborted.rollbackSucceeded, true)
  assert.equal(r.session.phase, 'Idle')
  assert.equal(r.session.isActive, false)
  // Catalog UID & trayGroupId must be reclaimed (no leaked IN_FLIGHT allocation).
  assert.equal((await r.capacities()).get(marine.id).freeDumps, capBefore)
  const rows = await ledger.listSpools()
  assert.equal(rows.length, 1)
  assert.equal(rows[0].spool.spoolId, written.record.spoolId)
})

test('P0: Tear-resume verification RF drop keeps AwaitingRetapSameTag instead of SafetyStopped and recovers on next tap', async t => {
  const { r, ledger } = await setup(t)
  const io = new FakeMifareTagIo('FUID')
  const origRead = io.readSingleBlock.bind(io)
  let dropFirstVerify = true
  let dropSecondVerify = false
  let block4ReadsDuringResume = 0
  io.readSingleBlock = async i => {
    // First write: drop RF during Verifying (after trailer 3 is written).
    if (i === 4 && io.writes.includes(3) && dropFirstVerify) {
      dropFirstVerify = false
      throw new Error('RF field dropped during Verifying #1')
    }
    // First resume: Precheck reads block 4 once; Verifying reads block 4 a second time -> drop RF there!
    if (i === 4 && dropSecondVerify) {
      block4ReadsDuringResume++
      if (block4ReadsDuringResume === 2) {
        dropSecondVerify = false
        throw new Error('RF field dropped during Verifying #2')
      }
    }
    return origRead(i)
  }
  const q = request(Eco.AMS_COMPATIBLE)
  const torn1 = await tap(r, r.write(q), io)
  assert.equal(torn1.status, 'TearInterrupted')
  assert.equal(r.session.phase, 'AwaitingRetapSameTag')
  assert.equal((await ledger.listSpools())[0].allocations[0].state, 'TEAR_PENDING')

  // Resume #1: all 16 sectors already locked (0 RF writes -> mutating=false), RF drops again in Verifying!
  dropSecondVerify = true
  const writesBefore = io.writes.length
  const torn2 = await tap(r, r.write(q), io)
  assert.equal(torn2.status, 'TearInterrupted')
  assert.equal(io.writes.length, writesBefore)
  assert.equal(r.session.phase, 'AwaitingRetapSameTag')
  assert.equal((await ledger.listSpools())[0].allocations[0].state, 'TEAR_PENDING')

  // Resume #2: succeeds with 0 RF writes and completes cleanly!
  const ok = await tap(r, r.write(q), io)
  assert.equal(ok.status, WriteStatus.Success)
  assert.equal(io.writes.length, writesBefore)
  assert.equal(r.session.phase, 'Completed')
  assert.equal((await ledger.listSpools())[0].allocations[0].state, 'WRITTEN')
})

test('P0: Dual-tag FUID Side-1 zero-write tear-resume transitions to AwaitingSideTwo and CUID self-test RF drop commits SELF_TEST_PENDING', async t => {
  // Subcase A: Dual-tag Side-1 zero-write verification must enter AwaitingSideTwo, not SafetyStopped.
  {
    const { r } = await setup(t)
    const io1 = new FakeMifareTagIo('FUID')
    const origRead = io1.readSingleBlock.bind(io1)
    let dropOnce = true
    io1.readSingleBlock = async i => {
      if (i === 4 && io1.writes.includes(3) && dropOnce) {
        dropOnce = false
        throw new Error('RF dropped during verify')
      }
      return origRead(i)
    }
    const q = request(Eco.AMS_COMPATIBLE, { dualTagCount: 2 })
    assert.equal((await tap(r, r.write(q), io1)).status, 'TearInterrupted')
    assert.equal(r.session.phase, 'AwaitingRetapSameTag')
    const writesBefore = io1.writes.length
    const side1 = await tap(r, r.write(q), io1)
    assert.equal(side1.status, WriteStatus.Success)
    assert.equal(io1.writes.length, writesBefore)
    assert.equal(r.session.phase, 'AwaitingSideTwo')
    const io2 = new FakeMifareTagIo('FUID')
    io2.blocks[0].set(bytes('0102030404'))
    const side2 = await tap(r, r.write({ ...q, tagIndex: 2, previousUid: side1.uidHex }), io2)
    assert.equal(side2.status, WriteStatus.Success)
    assert.equal(r.session.phase, 'Completed')
  }

  // Subcase B: CUID tear-resume where selfTest fails auth on i=0 (0 RF writes -> mutating=false) commits SELF_TEST_PENDING.
  {
    const cuidSettings = { ...defaults(), tagType: 'CUID', cuidAccessMode: 'REUSABLE_8F0787' }
    const { r, ledger } = await setup(t, cuidSettings)
    const io = new FakeMifareTagIo('CUID')
    const origRead = io.readSingleBlock.bind(io)
    let dropVerify = true
    io.readSingleBlock = async i => {
      if (i === 4 && io.writes.includes(3) && dropVerify) {
        dropVerify = false
        throw new Error('RF dropped in verify')
      }
      return origRead(i)
    }
    const q = request(Eco.AMS_COMPATIBLE, { settings: cuidSettings })
    assert.equal((await tap(r, r.write(q), io)).status, 'TearInterrupted')
    assert.equal(r.session.phase, 'AwaitingRetapSameTag')

    // On resume, allow Verifying (all 16 sectors) to pass, then fail selfTest's first auth(sector 0, keyA)!
    const origAuth = io.authenticateSector.bind(io)
    let sector0Auths = 0
    io.authenticateSector = async (s, k, a) => {
      // Sector 0 auth calls on resume: scan(0) (ff->false, keyA->true), before-read(0), block0-read(0), verify(0), then selfTest(0)!
      const ok = await origAuth(s, k, a)
      if (s === 0 && a && ok) {
        sector0Auths++
        if (sector0Auths >= 5) return false
      }
      return ok
    }
    const writesBefore = io.writes.length
    const res = await tap(r, r.write(q), io)
    assert.equal(res.status, WriteStatus.SelfTestInconclusive)
    assert.equal(io.writes.length, writesBefore)
    assert.equal(r.session.phase, 'SafetyStopped')
    const [row] = await ledger.listSpools()
    assert.equal(row.allocations[0].state, 'SELF_TEST_PENDING')
    assert.ok(row.allocations[0].writtenAt)
  }
})

test('P0: OpenPrintTag confirmed identical-content overwrite completes cleanly without looping in ConfirmOverwrite', async t => {
  const { r, ledger } = await setup(t)
  const io = new FakeNfcVTagIo()
  const q = request(Eco.OPEN_PRINT_TAG, { remainingWeightG: 350 })
  const first = await tap(r, r.write(q), io)
  assert.equal(first.status, WriteStatus.Success)

  // Write the EXACT same variant and remaining weight to the same tag.
  const ask = await tap(r, r.write(q), io)
  assert.equal(ask.status, WriteStatus.RequiresOverwriteConfirmation)
  assert.equal(r.session.phase, 'ConfirmOverwrite')

  const confirmed = await tap(r, r.write({ ...q, confirmedUid: ask.uidHex }), io)
  assert.equal(confirmed.status, WriteStatus.Success, confirmed.detail)
  assert.equal(r.session.phase, 'Completed')
  const rows = await ledger.listSpools()
  assert.equal(rows.length, 2)
  assert.deepEqual(rows.map(x => x.allocations[0].state), ['RECLAIMED', 'WRITTEN'])
})

test('P1: NoClassic latch clears on MIFARE_CLASSIC, legacy FULL_LOCK stays synced, and isNfcSupported false reports NoHardware', async t => {
  // 1. NoClassic latch clears persisted unsupportedMifareHardware when MIFARE_CLASSIC is seen.
  const store1 = new InMemorySettingsStore({ ...defaults(), unsupportedMifareHardware: true })
  const r1 = new SpoolSnapTapRuntime(new InMemorySpoolLedger(), store1, new NfcReaderBridge(), catalog, dumps)
  await r1.initialize()
  r1.bind()
  t.after(() => { r1.pauseForBackground(); r1.unbind() })
  assert.equal(r1.hardware(), HardwareState.NoClassic)
  const tagIo = new FakeMifareTagIo('FUID')
  assert.equal((await tap(r1, r1.write(request(Eco.AMS_COMPATIBLE)), tagIo)).status, WriteStatus.Success)
  await flushMicrotasks()
  assert.equal(r1.hardware(), HardwareState.Ready)
  assert.equal(r1.settings().unsupportedMifareHardware, false)
  assert.equal((await store1.getSettings()).unsupportedMifareHardware, false)

  // 2. Legacy FULL_LOCK_07878F edit via persistSettings keeps runtime.cached synced so NoClassic does not clobber soundEnabled or ACL.
  const legacy = { ...defaults(), tagType: 'CUID', cuidAccessMode: 'FULL_LOCK_07878F' }
  const store2 = new InMemorySettingsStore(legacy)
  const r2 = new SpoolSnapTapRuntime(new InMemorySpoolLedger(), store2, new NfcReaderBridge(), catalog, dumps)
  await r2.initialize()
  t.after(() => r2.pauseForBackground())
  const shown = await displaySettings(r2.settings(), store2)
  await persistSettings({ ...shown, soundEnabled: false }, r2, store2)
  const wait = r2.inspect(Eco.AMS_COMPATIBLE)
  r2.onTagDiscovered(noClassicCardInfo())
  assert.equal(await wait, undefined)
  await flushMicrotasks()
  const persisted = await store2.getSettings()
  assert.equal(persisted.cuidAccessMode, 'FULL_LOCK_07878F')
  assert.equal(persisted.soundEnabled, false)
  assert.equal(persisted.unsupportedMifareHardware, true)

  // 3. isNfcSupported() === false reports HardwareState.NoHardware even when canIUse is true.
  t.mock.method(nfcController, 'isNfcSupported', () => false)
  t.mock.method(nfcController, 'isNfcOpen', () => false)
  assert.equal(r1.hardware(), HardwareState.NoHardware)
})

test('P1: Corrupt write_sessions isolates runtime instead of crashing open, and UiServices.reopenRuntime recovers startup failure', async t => {
  // 1. Corrupt write_sessions.payload JSON isolates runtime without throwing from open().
  const ctx = {
    resourceManager: {
      async getRawFileContent(name) { return readFileSync(join(assets, name.replace(/^rfid\//, ''))) }
    }
  }
  t.after(() => ctx.db?.close())
  const r0 = await SpoolSnapTapRuntime.open(ctx)
  const io = new FakeMifareTagIo('FUID')
  const written = await tap(r0, r0.write(request(Eco.AMS_COMPATIBLE)), io)
  assert.equal(written.status, WriteStatus.Success)
  ctx.db.prepare('INSERT OR REPLACE INTO write_sessions (spoolId, payload) VALUES (?, ?)').run(written.record.spoolId, '{broken')

  const recovered = await SpoolSnapTapRuntime.open(ctx)
  assert.equal(recovered.catalog().length, 348)
  assert.equal(recovered.session.phase, 'SafetyStopped')
  assert.equal((await recovered.ledger()).length, 1)

  // 2. Transient startup failure leaves UiServices.reopenRuntime callable to recover cleanly.
  let failOnce = true
  const stage = await createStageAbility(t, {
    resourceManager: {
      async getRawFileContent(name) {
        if (failOnce) {
          failOnce = false
          throw new Error('Transient rawfile read failure')
        }
        return readFileSync(join(assets, name.replace(/^rfid\//, '')))
      }
    }
  })
  assert.equal(UiServices.actions, undefined)
  assert.equal(typeof UiServices.reopenRuntime, 'function')
  assert.equal(await UiServices.reopenRuntime(), true)
  assert.ok(UiServices.actions)
  assert.equal(UiServices.actions.catalog().length, 348)
  stage.ability.onWindowStageDestroy()
  assert.equal(UiServices.reopenRuntime, undefined)
})

test('P1/P2: Blank factory AMS tag is unwritten, BAMBU_UNLOCKED_RECOVERY wipes directly, and writeDraftFor resets EMPTY remaining', async t => {
  const cuidSettings = { ...defaults(), tagType: 'CUID', cuidAccessMode: 'REUSABLE_8F0787' }
  const { r } = await setup(t, cuidSettings)

  // Blank factory Classic tag is not decoded as a valid #00000000 Bambu tag.
  const blank = new FakeMifareTagIo()
  assert.equal(await tap(r, r.inspect(Eco.AMS_COMPATIBLE), blank), undefined)

  // BAMBU_UNLOCKED_RECOVERY (!factoryKeys && FF0780) allows direct CUID wipe & reclaims UID.
  const cuid = new FakeMifareTagIo('CUID')
  const out = await tap(r, r.write(request(Eco.AMS_COMPATIBLE, { settings: cuidSettings })), cuid)
  assert.equal(out.status, WriteStatus.Success)
  cuid.blocks[3].set(bytes('FF0780'), 6)
  const recovery = await tap(r, r.inspect(Eco.AMS_COMPATIBLE), cuid)
  assert.equal(recovery.canRestoreCuid, true)
  assert.equal(recovery.canWipeCuid, true)
  const wiped = await tap(r, r.manage(TagAction.Wipe, recovery, cuidSettings), cuid)
  assert.equal(wiped.status, WriteStatus.Success)
  assert.equal((await r.ledger())[0].status, 'EMPTY')

  // writeDraftFor resets remaining weight to spoolWeightG when cloning from an EMPTY spool.
  const emptyRecord = {
    protocolId: Eco.OPEN_PRINT_TAG, spoolId: 'old-empty', status: 'EMPTY',
    spoolWeightG: 750, remainingWeightG: 0
  }
  const draft = writeDraftFor(marine, Eco.OPEN_PRINT_TAG, emptyRecord)
  assert.equal(draft.weight, 750)
  assert.equal(draft.remaining, 750)
})

test('Auto-NFC #1: live inspect auto-arms without locking session, stays armed across consecutive tags and replaces inspected', async t => {
  const stage = await createStageAbility(t)
  const r = UiServices.actions
  const tag1 = new FakeNtagTagIo(504)
  tag1.uid = bytes('04010203040501')
  const tag2 = new FakeNtagTagIo(504)
  tag2.uid = bytes('04010203040502')
  assert.equal((await tap(r, r.write(request(Eco.OPEN_SPOOL)), tag1)).status, WriteStatus.Success)
  assert.equal((await tap(r, r.write(request(Eco.OPEN_SPOOL)), tag2)).status, WriteStatus.Success)

  const onBefore = stage.onCount
  const w = createEventWaiter()
  const liveToken = r.startLiveInspect(Eco.OPEN_SPOOL, w.listener)
  assert.ok(liveToken > 0)
  assert.equal(stage.onCount, onBefore + 1)
  assert.equal(r.session.readerOwner, undefined)
  assert.equal(r.session.canLeaveTab, true)
  assert.equal(r.session.canEdit, true)
  assert.equal(r.session.canSwitchSelection, true)
  assert.equal(w.events.at(-1).kind, LiveInspectEventKind.Armed)
  assert.equal(w.events.at(-1).token, liveToken)

  // Tap Tag 1.
  const firstDecoded = w.waitFor(e => e.kind === LiveInspectEventKind.Decoded)
  stage.reader(null, tagInfo(tag1))
  const d1 = await firstDecoded
  assert.deepEqual(w.events.map(e => e.kind), [LiveInspectEventKind.Armed, LiveInspectEventKind.Reading, LiveInspectEventKind.Decoded])
  assert.equal(d1.tag.uidHex, '04010203040501')
  assert.equal(stage.onCount, onBefore + 1)

  // Tap Tag 2 immediately while Tag 1 is shown -> no re-registration, replaces inspected!
  const secondDecoded = w.waitFor(e => e.kind === LiveInspectEventKind.Decoded)
  stage.reader(null, tagInfo(tag2))
  const d2 = await secondDecoded
  assert.equal(stage.onCount, onBefore + 1)
  assert.equal(d2.tag.uidHex, '04010203040502')
  assert.equal(r.session.readerOwner, undefined)

  r.stopLiveInspect(liveToken, true)
  assert.equal(stage.reader, null)
})

test('Auto-NFC #2: live inspect drops busy RF bounces, enforces 1200ms same-UID cooldown, 0ms for new UID or after error', async t => {
  const { r } = await setup(t)
  const tag1 = new FakeNtagTagIo(504)
  tag1.uid = bytes('04010203040511')
  const tag2 = new FakeNtagTagIo(504)
  tag2.uid = bytes('04010203040522')
  assert.equal((await tap(r, r.write(request(Eco.OPEN_SPOOL)), tag1)).status, WriteStatus.Success)
  assert.equal((await tap(r, r.write(request(Eco.OPEN_SPOOL)), tag2)).status, WriteStatus.Success)

  let now = 10000
  t.mock.method(Date, 'now', () => now)

  // Gate first read to test busy RF bounce drop.
  const origRead = tag1.readMultiplePages.bind(tag1)
  let releaseFirst
  const firstGate = new Promise(resolve => { releaseFirst = resolve })
  let blockFirst = true
  tag1.readMultiplePages = async p => {
    if (blockFirst) {
      blockFirst = false
      await firstGate
    }
    return origRead(p)
  }

  const w = createEventWaiter()
  assert.ok(r.startLiveInspect(Eco.OPEN_SPOOL, w.listener) > 0)
  const d1p = w.waitFor(e => e.kind === LiveInspectEventKind.Decoded)
  r.onTagDiscovered(tagInfo(tag1))
  // Bounce while still reading must be dropped silently.
  r.onTagDiscovered(tagInfo(tag1))
  r.onTagDiscovered(tagInfo(tag2))
  assert.equal(w.events.filter(e => e.kind === LiveInspectEventKind.Reading).length, 1)
  releaseFirst()
  await d1p
  assert.equal(w.events.at(-1).kind, LiveInspectEventKind.Decoded)

  // Same UID within 1200ms is ignored.
  now += 500
  r.onTagDiscovered(tagInfo(tag1))
  await flushMicrotasks(20)
  assert.equal(w.events.filter(e => e.kind === LiveInspectEventKind.Decoded).length, 1)

  // Same UID at >= 1200ms reads again.
  now += 750
  const d2p = w.waitFor(e => e.kind === LiveInspectEventKind.Decoded)
  r.onTagDiscovered(tagInfo(tag1))
  await d2p
  assert.equal(w.events.filter(e => e.kind === LiveInspectEventKind.Decoded).length, 2)

  // Different UID has 0ms cooldown.
  const d3p = w.waitFor(e => e.kind === LiveInspectEventKind.Decoded)
  r.onTagDiscovered(tagInfo(tag2))
  const d3 = await d3p
  assert.equal(w.events.filter(e => e.kind === LiveInspectEventKind.Decoded).length, 3)
  assert.equal(d3.tag.uidHex, '04010203040522')

  // Error resets cooldown (0ms immediate retry on same UID): both WrongChip and IoError clear cooldown.
  const wrongChip = new FakeMifareTagIo()
  const errP1 = w.waitFor(e => e.kind === LiveInspectEventKind.Error)
  r.onTagDiscovered(tagInfo(wrongChip))
  assert.equal((await errP1).errorCode, 'WrongChip')
  const d4p = w.waitFor(e => e.kind === LiveInspectEventKind.Decoded)
  r.onTagDiscovered(tagInfo(tag2))
  await d4p
  assert.equal(w.events.at(-1).kind, LiveInspectEventKind.Decoded)

  const blankNtag = new FakeNtagTagIo(504)
  blankNtag.uid = bytes('04010203040533')
  const errP2 = w.waitFor(e => e.kind === LiveInspectEventKind.Error)
  r.onTagDiscovered(tagInfo(blankNtag))
  assert.equal((await errP2).errorCode, 'IoError')
  const d5p = w.waitFor(e => e.kind === LiveInspectEventKind.Decoded)
  r.onTagDiscovered(tagInfo(tag2))
  await d5p
  assert.equal(w.events.at(-1).kind, LiveInspectEventKind.Decoded)
})

test('Auto-NFC #3: live inspect has no 30s timeout even after >60000ms elapsed', async t => {
  t.mock.timers.enable({ apis: ['setTimeout'] })
  const { r } = await setup(t)
  const tag1 = new FakeNtagTagIo(504)
  assert.equal((await tap(r, r.write(request(Eco.OPEN_SPOOL)), tag1)).status, WriteStatus.Success)

  const w = createEventWaiter()
  assert.ok(r.startLiveInspect(Eco.OPEN_SPOOL, w.listener) > 0)
  t.mock.timers.tick(65000)
  assert.equal(w.events.length, 1)
  assert.equal(w.events[0].kind, LiveInspectEventKind.Armed)

  const dp = w.waitFor(e => e.kind === LiveInspectEventKind.Decoded)
  r.onTagDiscovered(tagInfo(tag1))
  const decoded = await dp
  assert.equal(decoded.tag.uidHex, hex(tag1.uid))
})

test('Auto-NFC #4: preemption suspends live inspect (even mid-RF-read via liveReadPromise barrier), runs Backup/Wipe/write and re-arms', async t => {
  const cuidSettings = { ...defaults(), tagType: 'CUID', cuidAccessMode: 'REUSABLE_8F0787' }
  const { r } = await setup(t, cuidSettings)
  const cuid = new FakeMifareTagIo('CUID')
  const out = await tap(r, r.write(request(Eco.AMS_COMPATIBLE, { settings: cuidSettings })), cuid)
  assert.equal(out.status, WriteStatus.Success)

  const readerLog = []
  r.setReader((enabled, permit) => readerLog.push({ enabled, id: permit.operationId }))

  const w = createEventWaiter()
  assert.ok(r.startLiveInspect(Eco.AMS_COMPATIBLE, w.listener) > 0)
  // First decode tag via live inspect so this.inspected is populated.
  const firstDecoded = w.waitFor(e => e.kind === LiveInspectEventKind.Decoded)
  r.onTagDiscovered(tagInfo(cuid))
  const decoded = (await firstDecoded).tag

  // Backup preempts live inspect (preserving this.inspected!), succeeds, and auto-rearms.
  const backup = await r.manage(TagAction.Backup, decoded, cuidSettings)
  assert.equal(backup.status, WriteStatus.Success)
  assert.equal(w.events.at(-1).kind, LiveInspectEventKind.Armed)

  // Start a slow live read on a second tag, then preempt MID-RF-READ with manage(Wipe)!
  const slow = new FakeMifareTagIo('CUID')
  slow.blocks = structuredClone(cuid.blocks)
  slow.blocks[0] = bytes('AABBCCDD000804006263646566676869')
  const origAuth = slow.authenticateSector.bind(slow)
  let readInFlightResolve
  const readInFlight = new Promise(resolve => { readInFlightResolve = resolve })
  let unblockSlow
  const slowGate = new Promise(resolve => { unblockSlow = resolve })
  let pausedOnce = false
  slow.authenticateSector = async (s, k, a) => {
    if (!pausedOnce) {
      pausedOnce = true
      readInFlightResolve()
      await slowGate
    }
    return origAuth(s, k, a)
  }

  r.onTagDiscovered(tagInfo(slow))
  await readInFlight
  // Preempt live read mid-flight with manage(Wipe)!
  const wipePromise = r.manage(TagAction.Wipe, decoded, cuidSettings)
  assert.ok(w.events.some(e => e.kind === LiveInspectEventKind.Stopped && e.errorCode === 'Preempted'))
  // Unblock the aborted live read and tap the inspected CUID for Wipe!
  unblockSlow()
  r.onTagDiscovered(tagInfo(cuid))
  const wiped = await wipePromise
  assert.equal(wiped.status, WriteStatus.Success, wiped.detail)
  assert.equal(slow.connected, false)
  // Live inspect automatically re-armed after Wipe finished!
  assert.equal(w.events.at(-1).kind, LiveInspectEventKind.Armed)

  // Write also preempts live inspect and auto-rearms upon Completed!
  const fresh = new FakeMifareTagIo('CUID')
  const written = await tap(r, r.write(request(Eco.AMS_COMPATIBLE, { settings: cuidSettings })), fresh)
  assert.equal(written.status, WriteStatus.Success)
  assert.equal(w.events.at(-1).kind, LiveInspectEventKind.Armed)
})

test('Auto-NFC #5: background and NFC off suspend live inspect; foreground and NFC on auto-rearm without extra calls', async t => {
  let nfcOpen = true
  t.mock.method(nfcController, 'isNfcOpen', () => nfcOpen)
  const stage = await createStageAbility(t)
  const r = UiServices.actions
  const events = []
  assert.ok(r.startLiveInspect(Eco.OPEN_SPOOL, e => events.push(e)) > 0)
  assert.equal(stage.onCount, 1)
  assert.equal(events.at(-1).kind, LiveInspectEventKind.Armed)

  // Background -> suspends (tag.off).
  stage.ability.onBackground()
  assert.equal(stage.offCount, 1)
  assert.equal(events.at(-1).kind, LiveInspectEventKind.Stopped)
  assert.equal(events.at(-1).errorCode, 'Background')

  // Foreground -> auto-rearms (tag.on).
  stage.ability.onForeground()
  assert.equal(stage.onCount, 2)
  assert.equal(events.at(-1).kind, LiveInspectEventKind.Armed)

  // NFC off -> suspends (tag.off).
  nfcOpen = false
  stage.fireNfcState(nfcController.NfcState.STATE_OFF)
  assert.equal(stage.offCount, 2)
  assert.equal(events.at(-1).kind, LiveInspectEventKind.Stopped)
  assert.equal(events.at(-1).errorCode, 'NFC off')

  // NFC on -> auto-rearms without extra startLiveInspect call!
  nfcOpen = true
  stage.fireNfcState(nfcController.NfcState.STATE_ON)
  assert.equal(stage.onCount, 3)
  assert.equal(events.at(-1).kind, LiveInspectEventKind.Armed)
})

test('Auto-NFC #6: NoClassic during live inspect disarms AMS and emits NoClassic while OpenSpool stays armed', async t => {
  // 1. AMS live inspect disarms on NoClassic detection & emits Error('NoClassic').
  {
    const stage = await createStageAbility(t)
    const r = UiServices.actions
    const events = []
    assert.ok(r.startLiveInspect(Eco.AMS_COMPATIBLE, e => events.push(e)) > 0)
    assert.equal(stage.onCount, 1)
    stage.reader(null, noClassicCardInfo())
    await flushMicrotasks()
    assert.equal(r.hardware(), HardwareState.NoClassic)
    assert.equal(stage.offCount, 1)
    assert.equal(stage.reader, null)
    assert.equal(events.at(-1).kind, LiveInspectEventKind.Error)
    assert.equal(events.at(-1).errorCode, 'NoClassic')
  }

  // 2. OpenSpool live inspect stays armed on NoClassic and reads NTAG215 immediately after.
  {
    const stage = await createStageAbility(t)
    const r = UiServices.actions
    const ntag = new FakeNtagTagIo(504)
    assert.equal((await tap(r, r.write(request(Eco.OPEN_SPOOL)), ntag)).status, WriteStatus.Success)
    const onBefore = stage.onCount
    const offBefore = stage.offCount
    const w = createEventWaiter()
    assert.ok(r.startLiveInspect(Eco.OPEN_SPOOL, w.listener) > 0)
    assert.equal(stage.onCount, onBefore + 1)

    // Classic card on NoClassic phone -> marks hardware NoClassic, emits WrongChip, stays armed!
    const errP = w.waitFor(e => e.kind === LiveInspectEventKind.Error)
    stage.reader(null, noClassicCardInfo())
    const errEvt = await errP
    assert.equal(r.hardware(), HardwareState.NoClassic)
    assert.equal(stage.offCount, offBefore)
    assert.ok(stage.reader)
    assert.equal(errEvt.errorCode, 'WrongChip')

    // Tapping OpenSpool NTAG215 immediately succeeds while hardware is NoClassic!
    const decP = w.waitFor(e => e.kind === LiveInspectEventKind.Decoded)
    stage.reader(null, tagInfo(ntag))
    const decEvt = await decP
    assert.equal(decEvt.tag.uidHex, hex(ntag.uid))
  }
})

// ==================== Round-2 Audit Regression Tests (E1–E4, E6–E11, F19, F20) ====================

test('E1 (F01): FUID overwrite rollback failure persists AwaitingRollbackRecovery, releases unburned UID, permits Sector 0 restore only (no FUID wipe), and recovers across restart', async t => {
  const ctx = {
    resourceManager: {
      async getRawFileContent(name) { return readFileSync(join(assets, name.replace(/^rfid\//, ''))) }
    }
  }
  t.after(() => ctx.db?.close())
  const r1 = await SpoolSnapTapRuntime.open(ctx)
  const fuid = new FakeMifareTagIo('FUID')
  const first = await tap(r1, r1.write(request(Eco.AMS_COMPATIBLE)), fuid)
  assert.equal(first.status, WriteStatus.Success)
  const fuidUid = first.uidHex

  // Attempt confirmed CUID overwrite on the fused FUID, forcing Sector 0 restore to fail!
  const cuidSettings = { ...defaults(), tagType: 'CUID', cuidAccessMode: 'REUSABLE_8F0787' }
  const green = catalog.variants.find(v => v.nameEn === 'Bambu Green' && v.material === 'PLA Basic')
  const prompt = await tap(r1, r1.write(request(Eco.AMS_COMPATIBLE, { variant: green, settings: cuidSettings })), fuid)
  assert.equal(prompt.status, WriteStatus.RequiresOverwriteConfirmation)
  assert.equal(r1.session.phase, 'ConfirmOverwrite')

  fuid.failRestore = true
  const failedOut = await tap(r1, r1.write(request(Eco.AMS_COMPATIBLE, {
    variant: green, settings: cuidSettings, confirmedUid: prompt.uidHex
  })), fuid)
  assert.equal(failedOut.status, WriteStatus.ReadOnlyBlock0RollbackFailed)
  assert.equal(failedOut.rollbackSucceeded, false)
  assert.equal(failedOut.uidHex, fuidUid)
  assert.equal(r1.session.phase, 'AwaitingRollbackRecovery')
  assert.equal(r1.session.rollbackRecoveryUid, fuidUid)
  assert.equal(r1.session.canStartTap, false)
  assert.equal(AccessBits.mode(fuid.blocks[3]), AccessBitMode.FACTORY_BLANK_FF0780)
  // Unburned new catalog UID must be released (only the original FUID spool remains in ledger).
  const ledgerRows = await r1.ledger()
  assert.equal(ledgerRows.length, 1)
  assert.deepEqual(ledgerRows[0].writtenUids, [fuidUid])
  // New writes must be blocked while rollback recovery is pending.
  assert.equal((await r1.write(request(Eco.AMS_COMPATIBLE, { variant: green, settings: cuidSettings }))).detail, 'Busy')

  // Restart process: AwaitingRollbackRecovery must survive restart!
  const r2 = await SpoolSnapTapRuntime.open(ctx)
  assert.equal(r2.session.phase, 'AwaitingRollbackRecovery')
  assert.equal(r2.session.rollbackRecoveryUid, fuidUid)

  // Inspecting the FUID tag flags needsSector0RollbackRecovery, allows Restore ONLY, and forbids Wipe!
  const inspected = await tap(r2, r2.inspect(Eco.AMS_COMPATIBLE), fuid)
  assert.ok(inspected)
  assert.equal(inspected.uidHex, fuidUid)
  assert.equal(inspected.amsAccessMode, 'FF0780')
  assert.equal(inspected.needsSector0RollbackRecovery, true)
  assert.equal(inspected.canRestoreCuid, true)
  assert.equal(inspected.canWipeCuid, false)

  // Even attempting Wipe directly must fail while FUID recovery is active.
  assert.equal((await r2.manage(TagAction.Wipe, inspected, defaults())).status, WriteStatus.Error)

  // Restoring via recoverSector0Rollback() with original FUID restores 878787 and clears recovery!
  fuid.failRestore = false
  const recovered = await tap(r2, r2.recoverSector0Rollback(), fuid)
  assert.equal(recovered.status, WriteStatus.Success)
  assert.equal(recovered.uidHex, fuidUid)
  assert.equal(r2.session.phase, 'Idle')
  assert.equal(r2.session.rollbackRecoveryUid, '')

  // Re-inspecting confirms Sector 0 is back to 878787 and no recovery flag remains.
  const after = await tap(r2, r2.inspect(Eco.AMS_COMPATIBLE), fuid)
  assert.equal(after.amsAccessMode, '878787')
  assert.equal(after.needsSector0RollbackRecovery, undefined)
  assert.equal(after.canWipeCuid, false)
  assert.equal(after.canRestoreCuid, false)

  // Also verify Inspector manage(TagAction.Restore) path works even with FUID settings!
  const prompt2 = await tap(r2, r2.write(request(Eco.AMS_COMPATIBLE, { variant: green, settings: cuidSettings })), fuid)
  assert.equal(prompt2.status, WriteStatus.RequiresOverwriteConfirmation)
  fuid.failRestore = true
  const failed2 = await tap(r2, r2.write(request(Eco.AMS_COMPATIBLE, {
    variant: green, settings: cuidSettings, confirmedUid: prompt2.uidHex
  })), fuid)
  assert.equal(failed2.status, WriteStatus.ReadOnlyBlock0RollbackFailed)
  assert.equal(r2.session.phase, 'AwaitingRollbackRecovery')
  const inspectedAgain = await tap(r2, r2.inspect(Eco.AMS_COMPATIBLE), fuid)
  assert.equal(inspectedAgain.needsSector0RollbackRecovery, true)
  assert.equal(inspectedAgain.canRestoreCuid, true)
  assert.equal(inspectedAgain.canWipeCuid, false)
  fuid.failRestore = false
  const restoredViaManage = await tap(r2, r2.manage(TagAction.Restore, inspectedAgain, defaults()), fuid)
  assert.equal(restoredViaManage.status, WriteStatus.Success)
  assert.equal(r2.session.phase, 'Idle')
  assert.equal(AccessBits.mode(fuid.blocks[3]), AccessBitMode.BAMBU_ORIGINAL_878787)
})

test('E2 (F02): Wipe with uncertain post-Block-0 ACK stays WipeVerificationPending without reclaiming old UID until verified retap; distinguishes foreign vs local reclaim failure', async t => {
  const ctx = {
    resourceManager: {
      async getRawFileContent(name) { return readFileSync(join(assets, name.replace(/^rfid\//, ''))) }
    }
  }
  t.after(() => ctx.db?.close())
  const cuidSettings = { ...defaults(), tagType: 'CUID', cuidAccessMode: 'REUSABLE_8F0787' }
  const r1 = await SpoolSnapTapRuntime.open(ctx)
  await r1.saveSettings(cuidSettings)
  const cuid = new FakeMifareTagIo('CUID')
  const written = await tap(r1, r1.write(request(Eco.AMS_COMPATIBLE, { settings: cuidSettings })), cuid)
  assert.equal(written.status, WriteStatus.Success)
  const oldUid = written.uidHex

  const inspected = await tap(r1, r1.inspect(Eco.AMS_COMPATIBLE), cuid)
  assert.equal(inspected.canWipeCuid, true)

  // Simulate deceptive CUID: Block 0 ACK does NOT actually switch UID, and subsequent auth throws RF lost.
  const origWrite = cuid.writeSingleBlock.bind(cuid)
  const origAuth = cuid.authenticateSector.bind(cuid)
  let droppedAfterBlock0 = false
  cuid.writeSingleBlock = async (i, b) => {
    if (i === 0 && hex(b.slice(0, 4)) !== oldUid) {
      droppedAfterBlock0 = true
      return // ACK without modifying block 0!
    }
    return origWrite(i, b)
  }
  cuid.authenticateSector = async (...args) => {
    if (droppedAfterBlock0) throw new Error('RF lost after Block 0')
    return origAuth(...args)
  }

  const wiped = await tap(r1, r1.manage(TagAction.Wipe, inspected, cuidSettings), cuid)
  assert.equal(wiped.status, WriteStatus.WipeVerificationPending)
  assert.equal(wiped.uidHex, oldUid)
  const expectedBlankUid = wiped.expectedUidHex
  assert.match(expectedBlankUid, /^[0-9A-F]{8}$/)
  assert.notEqual(expectedBlankUid, oldUid)
  assert.notEqual(expectedBlankUid, '11223344')
  // Old UID must STILL be WRITTEN (NOT reclaimed!).
  assert.deepEqual((await r1.ledger())[0].writtenUids, [oldUid])
  assert.equal(r1.pendingWipeVerification()?.oldUidHex, oldUid)

  // Survives process restart; retapping card that still has oldUid keeps it occupied!
  cuid.writeSingleBlock = origWrite
  cuid.authenticateSector = origAuth
  const r2 = await SpoolSnapTapRuntime.open(ctx)
  assert.equal(r2.pendingWipeVerification()?.oldUidHex, oldUid)
  const stillOld = await tap(r2, r2.verifyPendingWipe(), cuid)
  assert.equal(stillOld.status, WriteStatus.WipeVerificationPending)
  assert.deepEqual((await r2.ledger())[0].writtenUids, [oldUid])

  // Now tap a card genuinely holding the expected wiped blank Block 0 header -> verified and reclaimed!
  const blankVerified = new FakeMifareTagIo('CUID')
  blankVerified.blocks[0].set(bytes(r2.pendingWipeVerification().expectedBlock0Hex), 0)
  const verifiedOut = await tap(r2, r2.verifyPendingWipe(), blankVerified)
  assert.equal(verifiedOut.status, WriteStatus.Success)
  assert.equal(verifiedOut.uidHex, expectedBlankUid)
  assert.equal(r2.pendingWipeVerification(), undefined)
  assert.equal((await r2.ledger())[0].status, 'EMPTY')

  // Foreign CUID (no local ledger entry) wipes cleanly to Success without WrittenLedgerFailed.
  const foreignRuntime = (await setup(t, cuidSettings)).r
  const foreignTag = new FakeMifareTagIo('CUID')
  const { r: writer } = await setup(t, cuidSettings)
  assert.equal((await tap(writer, writer.write(request(Eco.AMS_COMPATIBLE, { settings: cuidSettings })), foreignTag)).status, WriteStatus.Success)
  const foreignInspected = await tap(foreignRuntime, foreignRuntime.inspect(Eco.AMS_COMPATIBLE), foreignTag)
  const foreignWiped = await tap(foreignRuntime, foreignRuntime.manage(TagAction.Wipe, foreignInspected, cuidSettings), foreignTag)
  assert.equal(foreignWiped.status, WriteStatus.Success)

  // Local CUID where reclaim unexpectedly returns false must surface WrittenLedgerFailed.
  const { r: rFail, ledger: failLedger } = await setup(t, cuidSettings)
  const localTag = new FakeMifareTagIo('CUID')
  assert.equal((await tap(rFail, rFail.write(request(Eco.AMS_COMPATIBLE, { settings: cuidSettings })), localTag)).status, WriteStatus.Success)
  const localInspected = await tap(rFail, rFail.inspect(Eco.AMS_COMPATIBLE), localTag)
  t.mock.method(failLedger, 'reclaimWipedCuidUid', async () => false)
  const reclaimFailed = await tap(rFail, rFail.manage(TagAction.Wipe, localInspected, cuidSettings), localTag)
  assert.equal(reclaimFailed.status, WriteStatus.WrittenLedgerFailed)
})

test('E3 (F03): Confirmed CUID overwrite tearing at block 4, block 20, block 2, across process restart, and on dual-tag side 2 all resume cleanly', async t => {
  const cuidSettings = { ...defaults(), tagType: 'CUID', cuidAccessMode: 'REUSABLE_8F0787' }
  const green = catalog.variants.find(v => v.nameEn === 'Bambu Green' && v.material === 'PLA Basic')

  // 1. Single-tag overwrite tearing at block 4 (with process restart!), block 20, and block 2.
  for (const [tearBlock, restartAfterTear] of [[4, true], [20, false], [2, false]]) {
    const ctx = {
      resourceManager: {
        async getRawFileContent(name) { return readFileSync(join(assets, name.replace(/^rfid\//, ''))) }
      }
    }
    t.after(() => ctx.db?.close())
    let runtime = await SpoolSnapTapRuntime.open(ctx)
    const cuid = new FakeMifareTagIo('CUID')
    const initial = await tap(runtime, runtime.write(request(Eco.AMS_COMPATIBLE, { variant: marine, settings: cuidSettings })), cuid)
    assert.equal(initial.status, WriteStatus.Success)
    const oldUid = initial.uidHex

    const confirm = await tap(runtime, runtime.write(request(Eco.AMS_COMPATIBLE, { variant: green, settings: cuidSettings })), cuid)
    assert.equal(confirm.status, WriteStatus.RequiresOverwriteConfirmation)

    const origWrite = cuid.writeSingleBlock.bind(cuid)
    let tripped = false
    cuid.writeSingleBlock = async (i, b) => {
      if (!tripped && i === tearBlock) {
        tripped = true
        throw new Error('RF tear at block ' + tearBlock)
      }
      return origWrite(i, b)
    }
    const torn = await tap(runtime, runtime.write(request(Eco.AMS_COMPATIBLE, {
      variant: green, settings: cuidSettings, confirmedUid: confirm.uidHex
    })), cuid)
    assert.equal(torn.status, 'TearInterrupted')
    assert.equal(runtime.session.phase, 'AwaitingRetapSameTag')

    if (restartAfterTear) {
      runtime = await SpoolSnapTapRuntime.open(ctx)
      assert.equal(runtime.session.phase, 'AwaitingRetapSameTag')
    }

    cuid.writeSingleBlock = origWrite
    const resumed = await tap(runtime, runtime.write(request(Eco.AMS_COMPATIBLE, { variant: green, settings: cuidSettings })), cuid)
    assert.equal(resumed.status, WriteStatus.Success, 'Failed resume after block ' + tearBlock + ': ' + resumed.detail)
    assert.equal(runtime.session.phase, 'Completed')
    assert.notEqual(resumed.uidHex, oldUid)
    const rows = await runtime.ledger()
    assert.equal(rows.find(r => r.variantId === marine.id).status, 'EMPTY')
    assert.deepEqual(rows.find(r => r.variantId === green.id).writtenUids, [resumed.uidHex])
  }

  // 2. Double-sided spool: side 1 succeeds on blank CUID, side 2 overwrites a used Marine Blue CUID and tears at block 4.
  const { r } = await setup(t, cuidSettings)
  const tagSide1 = new FakeMifareTagIo('CUID')
  const tagSide2 = new FakeMifareTagIo('CUID')
  assert.equal((await tap(r, r.write(request(Eco.AMS_COMPATIBLE, { variant: marine, settings: cuidSettings })), tagSide2)).status, WriteStatus.Success)

  const s1 = await tap(r, r.write(request(Eco.AMS_COMPATIBLE, {
    variant: green, settings: cuidSettings, dualTagCount: 2, tagIndex: 1
  })), tagSide1)
  assert.equal(s1.status, WriteStatus.Success)
  assert.equal(r.session.phase, 'AwaitingSideTwo')

  const s2Confirm = await tap(r, r.write(request(Eco.AMS_COMPATIBLE, {
    variant: green, settings: cuidSettings, dualTagCount: 2, tagIndex: 2, previousUid: s1.uidHex
  })), tagSide2)
  assert.equal(s2Confirm.status, WriteStatus.RequiresOverwriteConfirmation)

  const origWrite2 = tagSide2.writeSingleBlock.bind(tagSide2)
  let tripped2 = false
  tagSide2.writeSingleBlock = async (i, b) => {
    if (!tripped2 && i === 4) { tripped2 = true; throw new Error('Side 2 tear') }
    return origWrite2(i, b)
  }
  const s2Torn = await tap(r, r.write(request(Eco.AMS_COMPATIBLE, {
    variant: green, settings: cuidSettings, dualTagCount: 2, tagIndex: 2, previousUid: s1.uidHex, confirmedUid: s2Confirm.uidHex
  })), tagSide2)
  assert.equal(s2Torn.status, 'TearInterrupted')
  assert.equal(r.session.phase, 'AwaitingRetapSameTag')

  tagSide2.writeSingleBlock = origWrite2
  const s2Done = await tap(r, r.write(request(Eco.AMS_COMPATIBLE, {
    variant: green, settings: cuidSettings, dualTagCount: 2, tagIndex: 2, previousUid: s1.uidHex
  })), tagSide2)
  assert.equal(s2Done.status, WriteStatus.Success)
  assert.equal(r.session.phase, 'Completed')
  assert.equal(s2Done.record.writtenUids.length, 2)
})

test('E4 (F04 + F20): Full 9,595-dump catalog reverse-lookup gate (0 wrong variants/colors), Ambiguous/Conflict handling, and partial Beige read/backup fidelity', async t => {
  const { r } = await setup(t)

  // 1. Exhaustive 9,595 unique catalog dumpIndex sweep: BOTH full color and stripped color must have ZERO wrong matches.
  let total = 0
  let wrongFull = 0
  let wrongNoColor = 0
  for (const v of catalog.variants) {
    for (const entry of v.dumps) {
      total++
      const raw = dumps.readDump(entry.dumpIndex).rawBytes768
      const parsed = BambuTagParser.decode(raw)
      const dFull = new Decoded(Eco.AMS_COMPATIBLE, bytes(entry.uidHex))
      dFull.colorHexes = parsed.allColorsHex.slice()
      if (parsed.materialId) dFull.extraFields.set('materialId', parsed.materialId)
      if (parsed.variantId) dFull.extraFields.set('variantId', parsed.variantId)
      const fullRes = await r.decode(dFull)
      if (fullRes.matchedVariantId !== v.id || fullRes.matchCertainty !== VariantMatchCertainty.Exact) wrongFull++

      const dNoColor = new Decoded(Eco.AMS_COMPATIBLE, bytes(entry.uidHex))
      dNoColor.colorHexes = []
      if (parsed.materialId) dNoColor.extraFields.set('materialId', parsed.materialId)
      if (parsed.variantId) dNoColor.extraFields.set('variantId', parsed.variantId)
      const noColorRes = await r.decode(dNoColor)
      if (noColorRes.matchedVariantId !== v.id || noColorRes.matchCertainty !== VariantMatchCertainty.Exact) wrongNoColor++
    }
  }
  assert.equal(total, 9595)
  assert.equal(wrongFull, 0)
  assert.equal(wrongNoColor, 0)

  // 2. Non-catalog UID (genuine factory tag not in dumps.bin): exact color resolves Pumpkin Orange; missing color is Ambiguous; tampered color is Conflict!
  const pumpkin = catalog.variants.find(v => v.nameEn === 'Pumpkin Orange' && v.material === 'PLA Basic')
  const unknownUid = bytes('DEADBEEF')
  const dExact = new Decoded(Eco.AMS_COMPATIBLE, unknownUid)
  dExact.extraFields.set('variantId', 'A00-A1')
  dExact.extraFields.set('materialId', 'GFA00')
  dExact.colorHexes = ['#' + pumpkin.primaryRgbaHex]
  const resExact = await r.decode(dExact)
  assert.equal(resExact.matchedVariantId, pumpkin.id)
  assert.equal(resExact.matchCertainty, VariantMatchCertainty.Exact)

  const dAmbig = new Decoded(Eco.AMS_COMPATIBLE, unknownUid)
  dAmbig.extraFields.set('variantId', 'A00-A1')
  dAmbig.extraFields.set('materialId', 'GFA00')
  dAmbig.colorHexes = []
  const resAmbig = await r.decode(dAmbig)
  assert.equal(resAmbig.matchedVariantId, undefined)
  assert.equal(resAmbig.matchCertainty, VariantMatchCertainty.Ambiguous)
  assert.ok(resAmbig.matchCandidateCount >= 2)

  const dConflict = new Decoded(Eco.AMS_COMPATIBLE, unknownUid)
  dConflict.extraFields.set('variantId', 'A00-A1')
  dConflict.extraFields.set('materialId', 'GFA00')
  dConflict.colorHexes = ['#00FF00FF']
  const resConflict = await r.decode(dConflict)
  assert.equal(resConflict.matchedVariantId, undefined)
  assert.equal(resConflict.matchCertainty, VariantMatchCertainty.Conflict)

  // 3. Damaged Beige tag (Sector 1 locked -> block 4..6 unreadable): matches Beige (not Bambu Green) AND marks partial read/backup!
  const beige = catalog.variants.find(v => v.nameEn === 'Beige' && v.material === 'PLA Basic')
  const beigeCard = new FakeMifareTagIo('FUID')
  assert.equal((await tap(r, r.write(request(Eco.AMS_COMPATIBLE, { variant: beige })), beigeCard)).status, WriteStatus.Success)
  beigeCard.blocks[1 * 4 + 3].set(bytes('123456789ABC'), 0) // Lock sector 1!
  const damaged = await tap(r, r.inspect(Eco.AMS_COMPATIBLE), beigeCard)
  assert.ok(damaged)
  assert.equal(damaged.matchedVariantId, beige.id)
  assert.equal(damaged.matchCertainty, VariantMatchCertainty.Exact)
  assert.equal(damaged.isPartialRead, true)
  assert.equal(damaged.readableSectorCount, 15)
  assert.equal(damaged.sectorModes[1], 'LOCKED')
  assert.notEqual(damaged.readableBlocksMask, 'FFFFFFFFFFFF')

  const backupOut = await r.manage(TagAction.Backup, damaged, defaults())
  assert.equal(backupOut.status, WriteStatus.Success)
  assert.equal(backupOut.partialBackup, true)
  const parsedBackup = JSON.parse(backupOut.backup)
  assert.equal(parsedBackup.isPartialRead, true)
  assert.equal(parsedBackup.readableSectorCount, 15)
  assert.equal(parsedBackup.readableBlocksMask, damaged.readableBlocksMask)
  const summaries = recentBackups([backupOut.backup])
  assert.equal(summaries[0].isPartialRead, true)
  assert.equal(summaries[0].readableSectorCount, 15)
})

test('E6 (F06): Stopping live inspect while NFC is off prevents phantom re-arm when NFC turns back on, and stale tokens cannot stop newer subscriptions', async t => {
  let nfcOpen = true
  t.mock.method(nfcController, 'isNfcOpen', () => nfcOpen)
  const stage = await createStageAbility(t)
  const r = UiServices.actions
  const events1 = []
  const t1 = r.startLiveInspect(Eco.OPEN_SPOOL, e => events1.push(e))
  assert.ok(t1 > 0)
  assert.equal(stage.onCount, 1)

  // Turn NFC off -> Stopped('NFC off')
  nfcOpen = false
  stage.fireNfcState(nfcController.NfcState.STATE_OFF)
  assert.equal(events1.at(-1).kind, LiveInspectEventKind.Stopped)

  // User leaves Inspector (e.g. opens Settings) -> unconditionally calls stopLiveInspect(t1, false)
  r.stopLiveInspect(t1, false)

  // Turn NFC back ON while still in Settings -> MUST NOT re-register readerMode!
  nfcOpen = true
  stage.fireNfcState(nfcController.NfcState.STATE_ON)
  assert.equal(stage.onCount, 1)
  assert.equal(stage.reader, null)

  // Stale token t1 cannot stop a newly started subscription t2!
  const events2 = []
  const t2 = r.startLiveInspect(Eco.OPEN_SPOOL, e => events2.push(e))
  assert.ok(t2 > t1)
  assert.equal(stage.onCount, 2)
  r.stopLiveInspect(t1, true)
  assert.ok(stage.reader)
  r.stopLiveInspect(t2, true)
  assert.equal(stage.reader, null)
})

test('E7 (F07): Serialized RF tail prevents quick re-entry from misreporting WrongChip or breaking subsequent write, and busy never triggers blank-CUID fallback', async t => {
  const { r } = await setup(t)
  const tagA = new FakeNtagTagIo(504)
  tagA.uid = bytes('040102030405A1')
  const tagB = new FakeNtagTagIo(504)
  tagB.uid = bytes('040102030405B2')
  const tagW = new FakeNtagTagIo(504)
  tagW.uid = bytes('040102030405C3')
  assert.equal((await tap(r, r.write(request(Eco.OPEN_SPOOL)), tagA)).status, WriteStatus.Success)
  assert.equal((await tap(r, r.write(request(Eco.OPEN_SPOOL)), tagB)).status, WriteStatus.Success)

  // Pause tag A mid-read inside NfcReaderBridge.
  const origReadA = tagA.readMultiplePages.bind(tagA)
  let startedAResolve
  const startedA = new Promise(resolve => { startedAResolve = resolve })
  let releaseA
  const gateA = new Promise(resolve => { releaseA = resolve })
  let blockA = true
  tagA.readMultiplePages = async p => {
    if (blockA) {
      blockA = false
      startedAResolve()
      await gateA
    }
    return origReadA(p)
  }

  const w1 = createEventWaiter()
  const t1 = r.startLiveInspect(Eco.OPEN_SPOOL, w1.listener)
  r.onTagDiscovered(tagInfo(tagA))
  await startedA

  // Leave and quickly re-enter Inspector while tag A is still blocked, then tap tag B.
  r.stopLiveInspect(t1, false)
  const w2 = createEventWaiter()
  const t2 = r.startLiveInspect(Eco.OPEN_SPOOL, w2.listener)
  r.onTagDiscovered(tagInfo(tagB))
  await flushMicrotasks(10)
  // Must NOT emit WrongChip while A is still occupying the RF tail!
  assert.equal(w2.events.some(e => e.kind === LiveInspectEventKind.Error && e.errorCode === 'WrongChip'), false)

  // Start a write before releasing tag A -> queues behind A on rfTail, skips stale B, and succeeds!
  const writePromise = r.write(request(Eco.OPEN_SPOOL))
  r.onTagDiscovered(tagInfo(tagW))
  releaseA()
  const writeOut = await writePromise
  assert.equal(writeOut.status, WriteStatus.Success, writeOut.detail)
  assert.equal(w2.events.some(e => e.errorCode === 'WrongChip'), false)
  r.stopLiveInspect(t2, true)
})

test('E8 (F08): manage(Wipe) publishes WaitingTag/CommittingRf/Verifying, rejects cancelManage after commit, and preserves ManageCompletionReceipt', async t => {
  const cuidSettings = { ...defaults(), tagType: 'CUID', cuidAccessMode: 'REUSABLE_8F0787' }
  const { r } = await setup(t, cuidSettings)
  const cuid = new FakeMifareTagIo('CUID')
  assert.equal((await tap(r, r.write(request(Eco.AMS_COMPATIBLE, { settings: cuidSettings })), cuid)).status, WriteStatus.Success)
  const oldUid = hex(cuid.uid)
  const inspected = await tap(r, r.inspect(Eco.AMS_COMPATIBLE), cuid)

  // 1. Cancel BEFORE commit succeeds (returns true).
  const preCommitPromise = r.manage(TagAction.Wipe, inspected, cuidSettings)
  assert.equal(r.session.managePhase, ManagePhase.WaitingTag)
  assert.equal(await r.cancelManage(r.session.tapEpoch), true)
  assert.equal((await preCommitPromise).detail, 'Cancelled')
  assert.equal(r.session.managePhase, ManagePhase.Idle)
  assert.equal(r.consumeManageReceipt(), undefined)

  // 2. Cancel AFTER commitRf has fired returns false and preserves real completion receipt!
  const inspected2 = await tap(r, r.inspect(Eco.AMS_COMPATIBLE), cuid)
  const origWrite = cuid.writeSingleBlock.bind(cuid)
  let commitEnteredResolve
  const commitEntered = new Promise(resolve => { commitEnteredResolve = resolve })
  let releaseCommit
  const commitGate = new Promise(resolve => { releaseCommit = resolve })
  let paused = false
  cuid.writeSingleBlock = async (i, b) => {
    if (!paused) {
      paused = true
      commitEnteredResolve()
      await commitGate
    }
    return origWrite(i, b)
  }

  const wipePromise = r.manage(TagAction.Wipe, inspected2, cuidSettings)
  const epoch = r.session.tapEpoch
  r.onTagDiscovered(tagInfo(cuid))
  await commitEntered
  assert.equal(r.session.managePhase, ManagePhase.CommittingRf)
  assert.equal(r.session.canLeaveTab, false)
  assert.equal(r.session.canDismissHost, false)
  // cancelManage after commit MUST return false!
  assert.equal(await r.cancelManage(epoch), false)
  releaseCommit()
  const wiped = await wipePromise
  assert.equal(wiped.status, WriteStatus.Success)
  assert.equal(r.session.managePhase, ManagePhase.Idle)
  const receipt = r.consumeManageReceipt()
  assert.ok(receipt)
  assert.equal(receipt.action, TagAction.Wipe)
  assert.equal(receipt.uidHex, oldUid)
  assert.equal(receipt.outcome.status, WriteStatus.Success)
  assert.equal(r.consumeManageReceipt(), undefined)
})

test('E9 (F10): Schema-corrupt SQLite write_sessions isolates cleanly without crashing open, preserves raw row, and retryRecovery re-reads safely', async t => {
  for (const badPayload of ['{"sessionId":"partial"}', '{"sessionId":"partial","acknowledged":"false"}']) {
    const ctx = {
      resourceManager: {
        async getRawFileContent(name) { return readFileSync(join(assets, name.replace(/^rfid\//, ''))) }
      }
    }
    t.after(() => ctx.db?.close())
    const r0 = await SpoolSnapTapRuntime.open(ctx)
    const io = new FakeMifareTagIo('FUID')
    const written = await tap(r0, r0.write(request(Eco.AMS_COMPATIBLE)), io)
    assert.equal(written.status, WriteStatus.Success)
    ctx.db.prepare('INSERT OR REPLACE INTO write_sessions (spoolId, payload) VALUES (?, ?)').run(written.record.spoolId, badPayload)

    const r1 = await SpoolSnapTapRuntime.open(ctx)
    assert.equal(r1.catalog().length, 348)
    assert.equal(r1.session.phase, 'SafetyStopped')
    assert.equal((await r1.ledger()).length, 1)
    assert.equal(await r1.retryRecovery(), false)
    assert.equal(r1.session.phase, 'SafetyStopped')
    // Raw corrupt payload remains untouched in SQLite.
    const row = ctx.db.prepare('SELECT payload FROM write_sessions WHERE spoolId = ?').get(written.record.spoolId)
    assert.equal(row.payload, badPayload)

    // Repairing the row lets retryRecovery() recover cleanly without restart!
    ctx.db.prepare('DELETE FROM write_sessions WHERE spoolId = ?').run(written.record.spoolId)
    assert.equal(await r1.retryRecovery(), true)
    assert.equal(r1.session.phase, 'Idle')
  }
})

test('E10 (F11): QIDI write refuses incompatible PC/Support materials pre-tap with UnsupportedMaterial and 0 NFC registrations', async t => {
  const { r } = await setup(t)
  let readerCalls = 0
  r.setReader(() => { readerCalls++ })
  const unsupportedNames = ['PC', 'PC FR', 'Support for PLA (New Version)', 'Support for PLA-PETG', 'Support for ABS']
  for (const mat of unsupportedNames) {
    const v = catalog.variants.find(item => item.material === mat)
    assert.ok(v, 'Expected catalog variant for ' + mat)
    assert.equal(isProtocolVariantSupported(Eco.QIDI_BOX, v), false)
    const out = await r.write(request(Eco.QIDI_BOX, { variant: v }))
    assert.equal(out.status, WriteStatus.UnsupportedMaterial)
  }
  assert.equal(readerCalls, 0)

  // Genuine QIDI-compatible PVA writes cleanly!
  const pva = catalog.variants.find(item => item.material === 'PVA')
  assert.equal(isProtocolVariantSupported(Eco.QIDI_BOX, pva), true)
  const card = new FakeMifareTagIo('CUID')
  const pvaOut = await tap(r, r.write(request(Eco.QIDI_BOX, { variant: pva })), card)
  assert.equal(pvaOut.status, WriteStatus.Success)
})

test('E11 (F15) + F19: probeClassicHardware clears NoClassic on AMS page and re-arms live inspect; legacy FULL_LOCK_07878F blocks AMS only while allowing OpenSpool/OpenPrintTag', async t => {
  // 1. F15: persisted unsupportedMifareHardware=true blocks AMS live inspect until probeClassicHardware() sees real Classic.
  const store = new InMemorySettingsStore({ ...defaults(), unsupportedMifareHardware: true })
  const r = new SpoolSnapTapRuntime(new InMemorySpoolLedger(), store, new NfcReaderBridge(), catalog, dumps)
  await r.initialize()
  t.after(() => r.pauseForBackground())
  const regLog = []
  r.setReader(enabled => regLog.push(enabled))
  const events = []
  r.startLiveInspect(Eco.AMS_COMPATIBLE, e => events.push(e))
  assert.equal(r.hardware(), HardwareState.NoClassic)
  assert.equal(regLog.length, 0)
  assert.equal(events.at(-1).kind, LiveInspectEventKind.Stopped)
  assert.equal(events.at(-1).errorCode, 'NoClassic')

  // Probing with non-Classic NFC-A keeps NoClassic.
  const p1 = r.probeClassicHardware()
  r.onTagDiscovered(noClassicCardInfo())
  assert.equal(await p1, HardwareState.NoClassic)
  assert.equal((await store.getSettings()).unsupportedMifareHardware, true)

  // Probing with genuine MIFARE Classic clears NoClassic in memory & on disk and auto-rearms AMS live inspect!
  const classicCard = new FakeMifareTagIo('FUID')
  const p2 = r.probeClassicHardware()
  r.onTagDiscovered(tagInfo(classicCard))
  assert.equal(await p2, HardwareState.Ready)
  assert.equal((await store.getSettings()).unsupportedMifareHardware, false)
  assert.equal(events.at(-1).kind, LiveInspectEventKind.Armed)

  // 2. F19: legacy FULL_LOCK_07878F blocks AMS writes while allowing OpenSpool & OpenPrintTag writes and keeping FULL_LOCK on disk.
  const legacySettings = { ...defaults(), tagType: 'CUID', cuidAccessMode: 'FULL_LOCK_07878F' }
  const legacyStore = new InMemorySettingsStore(legacySettings)
  const rLegacy = new SpoolSnapTapRuntime(new InMemorySpoolLedger(), legacyStore, new NfcReaderBridge(), catalog, dumps)
  await rLegacy.initialize()
  t.after(() => rLegacy.pauseForBackground())

  // AMS write with legacy FULL_LOCK is blocked.
  const amsBlocked = await rLegacy.write(request(Eco.AMS_COMPATIBLE, { settings: legacySettings }))
  assert.equal(amsBlocked.status, WriteStatus.Error)
  assert.match(amsBlocked.detail, /Unsupported access mode/)

  // Switching ecosystem to OpenSpool / OpenPrintTag writes cleanly even with FULL_LOCK_07878F retained!
  const openSpoolSettings = { ...legacySettings, selectedEcosystemId: Eco.OPEN_SPOOL }
  await persistSettings(openSpoolSettings, rLegacy, legacyStore)
  const ntag = new FakeNtagTagIo(504)
  const osOut = await tap(rLegacy, rLegacy.write(request(Eco.OPEN_SPOOL, { settings: openSpoolSettings })), ntag)
  assert.equal(osOut.status, WriteStatus.Success)

  const optSettings = { ...legacySettings, selectedEcosystemId: Eco.OPEN_PRINT_TAG }
  await persistSettings(optSettings, rLegacy, legacyStore)
  const nfcv = new FakeNfcVTagIo(78, 4)
  const optOut = await tap(rLegacy, rLegacy.write(request(Eco.OPEN_PRINT_TAG, { settings: optSettings })), nfcv)
  assert.equal(optOut.status, WriteStatus.Success)

  // Legacy setting value was preserved intact on disk!
  assert.equal((await legacyStore.getSettings()).cuidAccessMode, 'FULL_LOCK_07878F')
})

test('F01 (#46 Defect #1): Dual-tag Side 2 FUID rollback failure survives restart in AwaitingRollbackRecovery, blocks writes until restored, and resumes AwaitingSideTwo cleanly', async t => {
  const ctx = {
    resourceManager: {
      async getRawFileContent(name) { return readFileSync(join(assets, name.replace(/^rfid\//, ''))) }
    }
  }
  t.after(() => ctx.db?.close())
  const cuidSettings = { ...defaults(), tagType: 'CUID', cuidAccessMode: 'REUSABLE_8F0787' }
  const green = catalog.variants.find(v => v.nameEn === 'Bambu Green' && v.material === 'PLA Basic')

  // Pre-program an FUID tag that will be accidentally tapped during Side 2 CUID overwrite.
  const r1 = await SpoolSnapTapRuntime.open(ctx)
  const fuid = new FakeMifareTagIo('FUID')
  const fuidInit = await tap(r1, r1.write(request(Eco.AMS_COMPATIBLE, { variant: marine })), fuid)
  assert.equal(fuidInit.status, WriteStatus.Success)
  const fuidUid = fuidInit.uidHex

  // Start dual-tag Bambu Green CUID write: Side 1 succeeds -> AwaitingSideTwo.
  const side1Card = new FakeMifareTagIo('CUID')
  const s1 = await tap(r1, r1.write(request(Eco.AMS_COMPATIBLE, {
    variant: green, settings: cuidSettings, dualTagCount: 2, tagIndex: 1
  })), side1Card)
  assert.equal(s1.status, WriteStatus.Success)
  assert.equal(r1.session.phase, 'AwaitingSideTwo')

  // Side 2 taps the fused FUID, gets overwrite confirmation, then fails Sector 0 rollback!
  const s2Prompt = await tap(r1, r1.write(request(Eco.AMS_COMPATIBLE, {
    variant: green, settings: cuidSettings, dualTagCount: 2, tagIndex: 2, previousUid: s1.uidHex
  })), fuid)
  assert.equal(s2Prompt.status, WriteStatus.RequiresOverwriteConfirmation)
  fuid.failRestore = true
  const s2Fail = await tap(r1, r1.write(request(Eco.AMS_COMPATIBLE, {
    variant: green, settings: cuidSettings, dualTagCount: 2, tagIndex: 2,
    previousUid: s1.uidHex, confirmedUid: s2Prompt.uidHex
  })), fuid)
  assert.equal(s2Fail.status, WriteStatus.ReadOnlyBlock0RollbackFailed)
  assert.equal(r1.session.phase, 'AwaitingRollbackRecovery')
  assert.equal(r1.session.rollbackRecoveryUid, fuidUid)

  // Process restart: MUST stay in AwaitingRollbackRecovery (NOT revert to AwaitingSideTwo) and block writes!
  const r2 = await SpoolSnapTapRuntime.open(ctx)
  assert.equal(r2.session.phase, 'AwaitingRollbackRecovery')
  assert.equal(r2.session.rollbackRecoveryUid, fuidUid)
  assert.equal((await r2.write(request(Eco.AMS_COMPATIBLE, {
    variant: green, settings: cuidSettings, dualTagCount: 2, tagIndex: 2, previousUid: s1.uidHex
  }))).detail, 'Busy')

  // retryRecovery() must ALSO keep AwaitingRollbackRecovery while pendingRollback exists!
  assert.equal(await r2.retryRecovery(), true)
  assert.equal(r2.session.phase, 'AwaitingRollbackRecovery')
  assert.equal(r2.session.rollbackRecoveryUid, fuidUid)

  // Restoring Sector 0 on the FUID clears recovery and restores AwaitingSideTwo so Side 2 finishes!
  fuid.failRestore = false
  const restored = await tap(r2, r2.recoverSector0Rollback(), fuid)
  assert.equal(restored.status, WriteStatus.Success)
  assert.equal(r2.session.phase, 'AwaitingSideTwo')
  assert.equal(r2.session.rollbackRecoveryUid, '')

  const side2Card = new FakeMifareTagIo('CUID')
  const s2Done = await tap(r2, r2.write(request(Eco.AMS_COMPATIBLE, {
    variant: green, settings: cuidSettings, dualTagCount: 2, tagIndex: 2, previousUid: s1.uidHex
  })), side2Card)
  assert.equal(s2Done.status, WriteStatus.Success)
  assert.equal(r2.session.phase, 'Completed')
  assert.equal(s2Done.record.writtenUids.length, 2)
})

test('F10 (#46 Defect #3): Corrupt verified receipt journal stays isolated across retryRecovery and blocks writes until repaired', async t => {
  for (const badReceipt of ['{broken-receipt', '{"operationId":123}', JSON.stringify({
    operationId: 'missing-1', sessionId: 'missing', uid: '11223344', weight: 500,
    record: { spoolId: 'missing', protocolId: Eco.AMS_COMPATIBLE, variantId: marine.id, tagCount: 1 }
  })]) {
    const ctx = {
      resourceManager: {
        async getRawFileContent(name) { return readFileSync(join(assets, name.replace(/^rfid\//, ''))) }
      }
    }
    t.after(() => ctx.db?.close())
    // Seed a corrupt 'verified' entry in spool_pending_writes before opening runtime.
    const r0 = await SpoolSnapTapRuntime.open(ctx)
    ctx.stores.get('spool_pending_writes').set('verified', badReceipt)

    const r1 = await SpoolSnapTapRuntime.open(ctx)
    assert.equal(r1.session.phase, 'SafetyStopped', badReceipt)
    assert.equal((await r1.write(request(Eco.OPEN_SPOOL))).detail, 'Busy', badReceipt)

    // retryRecovery() MUST re-validate journal.get('verified'), return false, and keep writes blocked!
    assert.equal(await r1.retryRecovery(), false, badReceipt)
    assert.equal(r1.session.phase, 'SafetyStopped', badReceipt)
    assert.equal((await r1.write(request(Eco.OPEN_SPOOL))).detail, 'Busy', badReceipt)
    // Raw corrupt receipt remains preserved verbatim on disk.
    assert.equal(ctx.stores.get('spool_pending_writes').get('verified'), badReceipt)

    // Once repaired/cleared, retryRecovery() recovers cleanly and re-enables writes!
    ctx.stores.get('spool_pending_writes').delete('verified')
    assert.equal(await r1.retryRecovery(), true, badReceipt)
    assert.equal(r1.session.phase, 'Idle', badReceipt)
    const ntag = new FakeNtagTagIo(504)
    assert.equal((await tap(r1, r1.write(request(Eco.OPEN_SPOOL)), ntag)).status, WriteStatus.Success)
    r0.pauseForBackground()
  }
})

// ==================== Round-3 Hardening Wave Regression Tests (R01–R09, R11, R13) ====================

test('R01 [P0]: Bound pending wipe blocks markEmpty and NEVER reclaims a later FUID B or lets FUID C receive the same UID', async t => {
  const ctx = {
    resourceManager: {
      async getRawFileContent(name) { return readFileSync(join(assets, name.replace(/^rfid\//, ''))) }
    }
  }
  t.after(() => ctx.db?.close())
  const jeansBlue = catalog.variants.find(v => v.id === 'PLA/PLA-CF/Jeans Blue')
  assert.ok(jeansBlue && jeansBlue.dumps.length === 1)
  const singleUid = jeansBlue.dumps[0].uidHex.toUpperCase()
  const cuidSettings = { ...defaults(), tagType: 'CUID', cuidAccessMode: 'REUSABLE_8F0787' }
  const fuidSettings = { ...defaults(), tagType: 'FUID', cuidAccessMode: 'ORIGINAL_878787' }

  const r1 = await SpoolSnapTapRuntime.open(ctx)
  await r1.saveSettings(cuidSettings)
  const cardA = new FakeMifareTagIo('CUID')
  const writeA = await tap(r1, r1.write(request(Eco.AMS_COMPATIBLE, { variant: jeansBlue, settings: cuidSettings })), cardA)
  assert.equal(writeA.status, WriteStatus.Success)
  assert.equal(writeA.uidHex, singleUid)
  const spoolA = writeA.record.spoolId

  // Wipe CUID A: Block 0 actually switches UID, post-Block-0 auth throws RF lost -> WipeVerificationPending!
  const inspA = await tap(r1, r1.inspect(Eco.AMS_COMPATIBLE), cardA)
  const origWrite = cardA.writeSingleBlock.bind(cardA)
  const origAuth = cardA.authenticateSector.bind(cardA)
  let switched = false
  cardA.writeSingleBlock = async (i, b) => {
    await origWrite(i, b)
    if (i === 0 && hex(b.slice(0, 4)) !== singleUid) switched = true
  }
  cardA.authenticateSector = async (...args) => {
    if (switched) throw new Error('RF lost after Block 0 switch')
    return origAuth(...args)
  }
  const wipeA = await tap(r1, r1.manage(TagAction.Wipe, inspA, cuidSettings), cardA)
  assert.equal(wipeA.status, WriteStatus.WipeVerificationPending)
  cardA.writeSingleBlock = origWrite
  cardA.authenticateSector = origAuth

  // Restart runtime: ledger marks pendingUids + hasPendingWipe, and markEmpty(spoolA) MUST BE BLOCKED!
  const r2 = await SpoolSnapTapRuntime.open(ctx)
  const ledgerRows2 = await r2.ledger()
  assert.equal(ledgerRows2[0].hasPendingWipe, true)
  assert.match(ledgerRows2[0].pendingUids, /WIPE_PENDING/)
  assert.equal(r2.hasPendingWipeForSpool(spoolA), true)
  assert.equal(await r2.markEmpty(spoolA), false)

  // Even if someone externally forces spoolA terminal in SQLite and writes FUID B with the same singleUid:
  ctx.db.prepare("UPDATE tag_allocations SET state = 'RECLAIMED', reclaimedAt = 12345 WHERE spoolId = ?").run(spoolA)
  ctx.db.prepare("UPDATE spool_records SET status = 'EMPTY', emptiedAt = 12345 WHERE spoolId = ?").run(spoolA)
  const r3 = await SpoolSnapTapRuntime.open(ctx)
  const cardB = new FakeMifareTagIo('FUID')
  const writeB = await tap(r3, r3.write(request(Eco.AMS_COMPATIBLE, { variant: jeansBlue, settings: fuidSettings })), cardB)
  assert.equal(writeB.status, WriteStatus.Success)
  assert.equal(writeB.uidHex, singleUid)
  const spoolB = writeB.record.spoolId

  // Now verify genuine wiped card A: MUST resolve stale pending wipe idempotently WITHOUT touching FUID B!
  const verifyA = await tap(r3, r3.verifyPendingWipe(), cardA)
  assert.equal(verifyA.status, WriteStatus.Success)
  assert.equal(r3.pendingWipeVerifications().length, 0)
  const rowsAfterVerify = await r3.ledger()
  const recB = rowsAfterVerify.find(row => row.spoolId === spoolB)
  assert.equal(recB.status, 'ACTIVE')
  assert.deepEqual(recB.writtenUids, [singleUid])

  // Attempting to write FUID C MUST fail (EXHAUSTED) — NEVER issuing singleUid twice!
  const cardC = new FakeMifareTagIo('FUID')
  const writeC = await tap(r3, r3.write(request(Eco.AMS_COMPATIBLE, { variant: jeansBlue, settings: fuidSettings })), cardC)
  assert.equal(writeC.status, WriteStatus.Error)
  assert.match(writeC.detail, /EXHAUSTED/)
})

test('R02 [P1]: Per-operation unique random blank UID prevents an independently wiped card B from verifying card A', async t => {
  const ctx = {
    resourceManager: {
      async getRawFileContent(name) { return readFileSync(join(assets, name.replace(/^rfid\//, ''))) }
    }
  }
  t.after(() => ctx.db?.close())
  const cuidSettings = { ...defaults(), tagType: 'CUID', cuidAccessMode: 'REUSABLE_8F0787' }
  const r1 = await SpoolSnapTapRuntime.open(ctx)
  await r1.saveSettings(cuidSettings)

  // 1. Write & cleanly wipe card B first (generating card B's own unique random blank UID U_B).
  const cardB = new FakeMifareTagIo('CUID')
  const writeB = await tap(r1, r1.write(request(Eco.AMS_COMPATIBLE, { settings: cuidSettings })), cardB)
  assert.equal(writeB.status, WriteStatus.Success)
  const inspB = await tap(r1, r1.inspect(Eco.AMS_COMPATIBLE), cardB)
  const wipeB = await tap(r1, r1.manage(TagAction.Wipe, inspB, cuidSettings), cardB)
  assert.equal(wipeB.status, WriteStatus.Success)
  const blankUidB = hex(cardB.uid)

  // 2. Write card A, then wipe card A with ACK-no-persist + post-Block-0 RF lost.
  const cardA = new FakeMifareTagIo('CUID')
  const writeA = await tap(r1, r1.write(request(Eco.AMS_COMPATIBLE, { settings: cuidSettings })), cardA)
  assert.equal(writeA.status, WriteStatus.Success)
  const uidA = writeA.uidHex
  const inspA = await tap(r1, r1.inspect(Eco.AMS_COMPATIBLE), cardA)
  const origWriteA = cardA.writeSingleBlock.bind(cardA)
  const origAuthA = cardA.authenticateSector.bind(cardA)
  let droppedA = false
  cardA.writeSingleBlock = async (i, b) => {
    if (i === 0 && hex(b.slice(0, 4)) !== uidA) {
      droppedA = true
      return // ACK without updating block 0
    }
    return origWriteA(i, b)
  }
  cardA.authenticateSector = async (...args) => {
    if (droppedA) throw new Error('RF lost after Block 0')
    return origAuthA(...args)
  }
  const wipeA = await tap(r1, r1.manage(TagAction.Wipe, inspA, cuidSettings), cardA)
  assert.equal(wipeA.status, WriteStatus.WipeVerificationPending)
  assert.notEqual(wipeA.expectedUidHex, blankUidB)
  cardA.writeSingleBlock = origWriteA
  cardA.authenticateSector = origAuthA

  // 3. Restart -> tapping A (old UID), ordinary wrong card, AND wiped blank card B MUST ALL stay pending and keep A WRITTEN!
  const r2 = await SpoolSnapTapRuntime.open(ctx)
  assert.equal((await tap(r2, r2.verifyPendingWipe(), cardA)).status, WriteStatus.WipeVerificationPending)
  const wrongCard = new FakeMifareTagIo('CUID')
  wrongCard.blocks[0].set(bytes('AABBCCDD000804006263646566676869'), 0)
  assert.equal((await tap(r2, r2.verifyPendingWipe(), wrongCard)).status, WriteStatus.WipeVerificationPending)
  assert.equal((await tap(r2, r2.verifyPendingWipe(), cardB)).status, WriteStatus.WipeVerificationPending)
  const activeA = (await r2.ledger()).find(row => row.spoolId === writeA.record.spoolId)
  assert.equal(activeA.status, 'ACTIVE')
  assert.deepEqual(activeA.writtenUids, [uidA])
  assert.equal(r2.pendingWipeVerifications().length, 1)
})

test('R03 [P1]: Multi-pending wipes persist independently across restart and CardVerifiedPendingLedger retries without NFC tap', async t => {
  const ctx = {
    resourceManager: {
      async getRawFileContent(name) { return readFileSync(join(assets, name.replace(/^rfid\//, ''))) }
    }
  }
  t.after(() => ctx.db?.close())
  const cuidSettings = { ...defaults(), tagType: 'CUID', cuidAccessMode: 'REUSABLE_8F0787' }
  const r1 = await SpoolSnapTapRuntime.open(ctx)
  await r1.saveSettings(cuidSettings)

  const makePendingWipe = async () => {
    const card = new FakeMifareTagIo('CUID')
    const written = await tap(r1, r1.write(request(Eco.AMS_COMPATIBLE, { settings: cuidSettings })), card)
    assert.equal(written.status, WriteStatus.Success)
    const oldUid = written.uidHex
    const insp = await tap(r1, r1.inspect(Eco.AMS_COMPATIBLE), card)
    const origWrite = card.writeSingleBlock.bind(card)
    const origAuth = card.authenticateSector.bind(card)
    let switched = false
    card.writeSingleBlock = async (i, b) => {
      await origWrite(i, b)
      if (i === 0 && hex(b.slice(0, 4)) !== oldUid) switched = true
    }
    card.authenticateSector = async (...args) => {
      if (switched) throw new Error('RF lost after switch')
      return origAuth(...args)
    }
    const wipe = await tap(r1, r1.manage(TagAction.Wipe, insp, cuidSettings), card)
    assert.equal(wipe.status, WriteStatus.WipeVerificationPending)
    card.writeSingleBlock = origWrite
    card.authenticateSector = origAuth
    return { card, spoolId: written.record.spoolId, oldUid, expectedUid: wipe.expectedUidHex }
  }

  const a = await makePendingWipe()
  const b = await makePendingWipe()
  assert.notEqual(a.expectedUid, b.expectedUid)

  // Restart: BOTH pending wipes must survive!
  const r2 = await SpoolSnapTapRuntime.open(ctx)
  assert.equal(r2.pendingWipeVerifications().length, 2)
  assert.equal(r2.session.pendingWipeCount, 2)

  // Verify B first -> succeeds and leaves A pending!
  const verifyB = await tap(r2, r2.verifyPendingWipe(), b.card)
  assert.equal(verifyB.status, WriteStatus.Success)
  assert.equal(r2.pendingWipeVerifications().length, 1)
  assert.equal(r2.pendingWipeVerifications()[0].oldUidHex, a.oldUid)

  // Inject reclaim failure on A -> card is verified, transitions to CardVerifiedPendingLedger (NOT deleted!)
  const realReclaim = r2.repository.reclaimWipedCuidUid.bind(r2.repository)
  let failOnce = true
  r2.repository.reclaimWipedCuidUid = async (...args) => {
    if (failOnce) { failOnce = false; return false }
    return realReclaim(...args)
  }
  const verifyAFail = await tap(r2, r2.verifyPendingWipe(), a.card)
  assert.equal(verifyAFail.status, WriteStatus.WrittenLedgerFailed)
  assert.equal(r2.pendingWipeVerifications().length, 1)
  assert.equal(r2.pendingWipeVerifications()[0].phase, 'CardVerifiedPendingLedger')

  // Survives restart in CardVerifiedPendingLedger and settles via retryPendingWipeLedger() with ZERO NFC tap!
  const r3 = await SpoolSnapTapRuntime.open(ctx)
  assert.equal(r3.pendingWipeVerifications().length, 1)
  assert.equal(r3.pendingWipeVerifications()[0].phase, 'CardVerifiedPendingLedger')
  const settled = await r3.retryPendingWipeLedger()
  assert.equal(settled.status, WriteStatus.Success)
  assert.equal(r3.pendingWipeVerifications().length, 0)
  const finalLedger = await r3.ledger()
  assert.equal(finalLedger.every(row => row.status === 'EMPTY'), true)
})

test('R04 [P1] + R11 [P2]: Tear-resume rollback failure enters AwaitingRollbackRecovery, blocks abandon/write, survives restart, and clears stale notice on Side 2 recovery', async t => {
  const ctx = {
    resourceManager: {
      async getRawFileContent(name) { return readFileSync(join(assets, name.replace(/^rfid\//, ''))) }
    }
  }
  t.after(() => ctx.db?.close())
  const cuidSettings = { ...defaults(), tagType: 'CUID', cuidAccessMode: 'REUSABLE_8F0787' }
  const green = catalog.variants.find(v => v.nameEn === 'Bambu Green' && v.material === 'PLA Basic')

  // 1. Single-side: FUID overwrite tears at block 3 -> resumes with failRestore=true -> AwaitingRollbackRecovery!
  const r1 = await SpoolSnapTapRuntime.open(ctx)
  const fuid = new FakeMifareTagIo('FUID')
  const fuidInit = await tap(r1, r1.write(request(Eco.AMS_COMPATIBLE, { variant: marine })), fuid)
  assert.equal(fuidInit.status, WriteStatus.Success)
  const fuidUid = fuidInit.uidHex

  const prompt = await tap(r1, r1.write(request(Eco.AMS_COMPATIBLE, { variant: green, settings: cuidSettings })), fuid)
  assert.equal(prompt.status, WriteStatus.RequiresOverwriteConfirmation)

  const origWrite = fuid.writeSingleBlock.bind(fuid)
  let tearOnce = true
  fuid.writeSingleBlock = async (i, b) => {
    if (tearOnce && i === 3) { tearOnce = false; throw new Error('Block 3 tear') }
    return origWrite(i, b)
  }
  const torn = await tap(r1, r1.write(request(Eco.AMS_COMPATIBLE, {
    variant: green, settings: cuidSettings, confirmedUid: prompt.uidHex
  })), fuid)
  assert.equal(torn.status, 'TearInterrupted')
  assert.equal(r1.session.phase, 'AwaitingRetapSameTag')

  fuid.writeSingleBlock = origWrite
  fuid.failRestore = true
  const resumeFail = await tap(r1, r1.write(request(Eco.AMS_COMPATIBLE, {
    variant: green, settings: cuidSettings
  })), fuid)
  assert.equal(resumeFail.status, WriteStatus.ReadOnlyBlock0RollbackFailed)
  assert.equal(resumeFail.rollbackSucceeded, false)
  assert.equal(r1.session.phase, 'AwaitingRollbackRecovery')
  assert.equal(r1.session.rollbackRecoveryUid, fuidUid)
  assert.equal(await r1.abandonSession(r1.session.sessionId), false)

  // Restart keeps AwaitingRollbackRecovery and restores Sector 0 cleanly!
  const r2 = await SpoolSnapTapRuntime.open(ctx)
  assert.equal(r2.session.phase, 'AwaitingRollbackRecovery')
  assert.equal(r2.session.rollbackRecoveryUid, fuidUid)
  fuid.failRestore = false
  assert.equal((await tap(r2, r2.recoverSector0Rollback(), fuid)).status, WriteStatus.Success)
  assert.equal(r2.session.phase, 'Idle')

  // 2. R11: Dual-tag Side 2 rollback recovery clears stale ReadOnlyBlock0RollbackFailed statusNotice!
  const s1Card = new FakeMifareTagIo('CUID')
  const s1 = await tap(r2, r2.write(request(Eco.AMS_COMPATIBLE, {
    variant: green, settings: cuidSettings, dualTagCount: 2, tagIndex: 1
  })), s1Card)
  assert.equal(s1.status, WriteStatus.Success)
  const s2Prompt = await tap(r2, r2.write(request(Eco.AMS_COMPATIBLE, {
    variant: green, settings: cuidSettings, dualTagCount: 2, tagIndex: 2, previousUid: s1.uidHex
  })), fuid)
  fuid.failRestore = true
  const s2Fail = await tap(r2, r2.write(request(Eco.AMS_COMPATIBLE, {
    variant: green, settings: cuidSettings, dualTagCount: 2, tagIndex: 2,
    previousUid: s1.uidHex, confirmedUid: s2Prompt.uidHex
  })), fuid)
  assert.equal(s2Fail.status, WriteStatus.ReadOnlyBlock0RollbackFailed)
  assert.equal(r2.session.statusNotice, WriteStatus.ReadOnlyBlock0RollbackFailed)
  fuid.failRestore = false
  assert.equal((await tap(r2, r2.recoverSector0Rollback(), fuid)).status, WriteStatus.Success)
  assert.equal(r2.session.phase, 'AwaitingSideTwo')
  assert.equal(r2.session.statusNotice, '')
})

test('R05 [P1]: Rollback persistence faults (Preferences.put failure, corrupt rollback JSON, releaseUnburnedInFlight throw/false) never unblock writes and keep recovery reachable', async t => {
  const cuidSettings = { ...defaults(), tagType: 'CUID', cuidAccessMode: 'REUSABLE_8F0787' }
  const green = catalog.variants.find(v => v.nameEn === 'Bambu Green' && v.material === 'PLA Basic')

  const makeCtx = () => {
    const ctx = {
      resourceManager: {
        async getRawFileContent(name) { return readFileSync(join(assets, name.replace(/^rfid\//, ''))) }
      }
    }
    t.after(() => ctx.db?.close())
    return ctx
  }

  // Case 1A: Pre-unlock WAL put fails BEFORE touching Sector 0 -> 0 RF writes, ACL stays 878787, safe abort!
  {
    const ctx = makeCtx()
    const r = await SpoolSnapTapRuntime.open(ctx)
    const fuid = new FakeMifareTagIo('FUID')
    const init = await tap(r, r.write(request(Eco.AMS_COMPATIBLE, { variant: marine })), fuid)
    const prompt = await tap(r, r.write(request(Eco.AMS_COMPATIBLE, { variant: green, settings: cuidSettings })), fuid)
    const writesBefore = fuid.writes.length
    const realPut = r.journal.put.bind(r.journal)
    r.journal.put = async (k, v) => {
      if (k.startsWith('sector0-recovery-')) throw new Error('Disk full before unlock')
      return realPut(k, v)
    }
    fuid.failRestore = true
    const out = await tap(r, r.write(request(Eco.AMS_COMPATIBLE, {
      variant: green, settings: cuidSettings, confirmedUid: prompt.uidHex
    })), fuid)
    assert.equal(out.status, WriteStatus.Error)
    assert.equal(fuid.writes.length, writesBefore)
    assert.equal(AccessBits.mode(fuid.blocks[3]), AccessBitMode.BAMBU_ORIGINAL_878787)
    assert.equal(ctx.stores.get('spool_pending_writes').has('sector0-recovery-' + init.uidHex), false)
  }

  // Case 1B: Pre-unlock WAL succeeds, rollback fails, post-unlock upgrade put fails ->
  // durable PreUnlockIntent survives restart, blocks abandonSession/writes, retryRecovery preserves recovery, and recovery restores 878787!
  {
    const ctx = makeCtx()
    const r = await SpoolSnapTapRuntime.open(ctx)
    const fuid = new FakeMifareTagIo('FUID')
    const init = await tap(r, r.write(request(Eco.AMS_COMPATIBLE, { variant: marine })), fuid)
    const prompt = await tap(r, r.write(request(Eco.AMS_COMPATIBLE, { variant: green, settings: cuidSettings })), fuid)
    const realPut = r.journal.put.bind(r.journal)
    let recoveryPutCount = 0
    r.journal.put = async (k, v) => {
      if (k.startsWith('sector0-recovery-') && ++recoveryPutCount >= 2) throw new Error('Disk full on upgrade')
      return realPut(k, v)
    }
    fuid.failRestore = true
    const out = await tap(r, r.write(request(Eco.AMS_COMPATIBLE, {
      variant: green, settings: cuidSettings, confirmedUid: prompt.uidHex
    })), fuid)
    assert.equal(out.status, WriteStatus.ReadOnlyBlock0RollbackFailed)
    assert.equal(r.session.phase, 'SafetyStopped')
    assert.equal(r.session.rollbackRecoveryUid, init.uidHex)
    assert.equal((await r.write(request(Eco.AMS_COMPATIBLE, { variant: green, settings: cuidSettings }))).detail, 'Busy')
    // Same-process retryRecovery() MUST preserve in-memory recovery!
    assert.equal(await r.retryRecovery(), true)
    assert.equal(r.session.rollbackRecoveryUid, init.uidHex)
    assert.equal(await r.abandonSession(r.session.sessionId), false)
    // Restart loads durable PreUnlockIntent from disk -> stays SafetyStopped + rollbackRecoveryUid, blocks abandon & writes, and recovers!
    const reopened = await SpoolSnapTapRuntime.open(ctx)
    assert.equal(reopened.session.phase, 'SafetyStopped')
    assert.equal(reopened.session.rollbackRecoveryUid, init.uidHex)
    assert.equal(await reopened.abandonSession(reopened.session.sessionId), false)
    assert.equal((await reopened.write(request(Eco.AMS_COMPATIBLE, { variant: green, settings: cuidSettings }))).detail, 'Busy')
    fuid.failRestore = false
    assert.equal((await tap(reopened, reopened.recoverSector0Rollback(), fuid)).status, WriteStatus.Success)
    assert.equal(AccessBits.mode(fuid.blocks[3]), AccessBitMode.BAMBU_ORIGINAL_878787)
    assert.equal(reopened.session.statusNotice, '')
    assert.equal(await reopened.abandonSession(reopened.session.sessionId), true)
    assert.equal(reopened.session.phase, 'Idle')
  }

  // Case 2: Corrupt sector0-recovery-* JSON on disk isolates to SafetyStopped and retryRecovery returns false until repaired.
  {
    const ctx = makeCtx()
    await SpoolSnapTapRuntime.open(ctx)
    ctx.stores.get('spool_pending_writes').set('sector0-recovery-AABBCCDD', '{corrupt')
    const r = await SpoolSnapTapRuntime.open(ctx)
    assert.equal(r.session.phase, 'SafetyStopped')
    assert.equal(await r.retryRecovery(), false)
    assert.equal((await r.write(request(Eco.OPEN_SPOOL))).detail, 'Busy')
    ctx.stores.get('spool_pending_writes').delete('sector0-recovery-AABBCCDD')
    assert.equal(await r.retryRecovery(), true)
    assert.equal(r.session.phase, 'Idle')
  }

  // Case 3 & 4: releaseUnburnedInFlight throws OR returns false -> recovery record ALREADY persisted before release,
  // stays SafetyStopped across restart, blocks new writes, AND recoverSector0Rollback() succeeds!
  for (const mode of ['throw', 'false']) {
    const ctx = makeCtx()
    const r = await SpoolSnapTapRuntime.open(ctx)
    const fuid = new FakeMifareTagIo('FUID')
    const init = await tap(r, r.write(request(Eco.AMS_COMPATIBLE, { variant: marine })), fuid)
    const prompt = await tap(r, r.write(request(Eco.AMS_COMPATIBLE, { variant: green, settings: cuidSettings })), fuid)
    r.repository.releaseUnburnedInFlight = async () => {
      if (mode === 'throw') throw new Error('RDB lock')
      return false
    }
    fuid.failRestore = true
    const out = await tap(r, r.write(request(Eco.AMS_COMPATIBLE, {
      variant: green, settings: cuidSettings, confirmedUid: prompt.uidHex
    })), fuid)
    assert.equal(out.status, WriteStatus.ReadOnlyBlock0RollbackFailed, mode)
    assert.equal(r.session.phase, 'SafetyStopped', mode)
    assert.equal(r.session.rollbackRecoveryUid, init.uidHex, mode)
    assert.ok(ctx.stores.get('spool_pending_writes').has('sector0-recovery-' + init.uidHex), mode)

    // Restart preserves SafetyStopped + rollbackRecoveryUid, blocks writes, and lets recoverSector0Rollback() restore Sector 0!
    const reopened = await SpoolSnapTapRuntime.open(ctx)
    assert.equal(reopened.session.phase, 'SafetyStopped', mode)
    assert.equal(reopened.session.rollbackRecoveryUid, init.uidHex, mode)
    assert.equal((await reopened.write(request(Eco.AMS_COMPATIBLE, { variant: green, settings: cuidSettings }))).detail, 'Busy', mode)
    fuid.failRestore = false
    assert.equal((await tap(reopened, reopened.recoverSector0Rollback(), fuid)).status, WriteStatus.Success, mode)
    assert.equal(AccessBits.mode(fuid.blocks[3]), AccessBitMode.BAMBU_ORIGINAL_878787, mode)
  }
})

test('R06 + R07 + R08 [P1]: probeClassicHardware works during AwaitingRollbackRecovery; zero/undefined token never stops another owner; operationId-scoped receipts', async t => {
  // 1. R06: NoClassic + AwaitingRollbackRecovery -> probeClassicHardware succeeds read-only (0 writes), keeps writes/wipes blocked, then Sector 0 restores!
  const ctx = {
    resourceManager: {
      async getRawFileContent(name) { return readFileSync(join(assets, name.replace(/^rfid\//, ''))) }
    }
  }
  t.after(() => ctx.db?.close())
  const cuidSettings = { ...defaults(), tagType: 'CUID', cuidAccessMode: 'REUSABLE_8F0787' }
  const green = catalog.variants.find(v => v.nameEn === 'Bambu Green' && v.material === 'PLA Basic')
  const r = await SpoolSnapTapRuntime.open(ctx)
  const fuid = new FakeMifareTagIo('FUID')
  await tap(r, r.write(request(Eco.AMS_COMPATIBLE, { variant: marine })), fuid)
  const prompt = await tap(r, r.write(request(Eco.AMS_COMPATIBLE, { variant: green, settings: cuidSettings })), fuid)
  fuid.failRestore = true
  await tap(r, r.write(request(Eco.AMS_COMPATIBLE, { variant: green, settings: cuidSettings, confirmedUid: prompt.uidHex })), fuid)
  assert.equal(r.session.phase, 'AwaitingRollbackRecovery')

  // Simulate NoClassic detected while in AwaitingRollbackRecovery.
  const events = []
  const tRec = r.startLiveInspect(Eco.AMS_COMPATIBLE, e => events.push(e))
  r.onTagDiscovered(noClassicCardInfo())
  assert.equal(r.hardware(), HardwareState.NoClassic)
  const writesBeforeProbe = fuid.writes.length
  const probePromise = r.probeClassicHardware()
  r.onTagDiscovered(tagInfo(fuid))
  assert.equal(await probePromise, HardwareState.Ready)
  assert.equal(fuid.writes.length, writesBeforeProbe) // strictly read-only!
  assert.equal((await r.write(request(Eco.OPEN_SPOOL))).detail, 'Busy') // writes still blocked!
  r.stopLiveInspect(tRec, false)

  // 2. R07: stopLiveInspect(0) and stopLiveInspect(undefined) MUST NOT stop an active positive token!
  let readerActive = false
  r.setReader(enabled => { readerActive = enabled })
  const tNew = r.startLiveInspect(Eco.OPEN_SPOOL, () => {})
  assert.ok(tNew > 0)
  assert.equal(readerActive, true)
  r.stopLiveInspect(0, true)
  r.stopLiveInspect(undefined, true)
  assert.equal(readerActive, true)
  r.stopLiveInspect(tNew, true)
  assert.equal(readerActive, false)

  // 3. R08: consumeManageReceipt(operationId) matches operationId and leaves unmatched receipts queued!
  fuid.failRestore = false
  const restored = await tap(r, r.recoverSector0Rollback(), fuid)
  assert.equal(restored.status, WriteStatus.Success)
  assert.ok(restored.operationId)
  assert.equal(r.consumeManageReceipt('wrong-op-id'), undefined)
  const receipt = r.consumeManageReceipt(restored.operationId)
  assert.ok(receipt)
  assert.equal(receipt.operationId, restored.operationId)
  assert.equal(receipt.outcome.status, WriteStatus.Success)
  assert.equal(r.consumeManageReceipt(), undefined)
})

test('R09 [P1]: All 6 receipt & cross-row write_sessions mutations isolate cleanly without mutating allocations or deleting raw rows', async t => {
  const makeCtx = () => {
    const ctx = {
      resourceManager: {
        async getRawFileContent(name) { return readFileSync(join(assets, name.replace(/^rfid\//, ''))) }
      }
    }
    t.after(() => ctx.db?.close())
    return ctx
  }

  // Helper that creates a real pending 'verified' receipt by making markTagWritten return false once.
  const seedRealVerified = async ctx => {
    const r = await SpoolSnapTapRuntime.open(ctx)
    const origMark = r.repository.markTagWritten.bind(r.repository)
    r.repository.markTagWritten = async () => false
    const card = new FakeMifareTagIo('FUID')
    const out = await tap(r, r.write(request(Eco.AMS_COMPATIBLE)), card)
    assert.equal(out.status, WriteStatus.WrittenLedgerFailed)
    r.repository.markTagWritten = origMark
    const raw = ctx.stores.get('spool_pending_writes').get('verified')
    assert.ok(typeof raw === 'string')
    return JSON.parse(raw)
  }

  // Mutations 1..3: createdAt='invalid', warning=false, record.status='EMPTY'
  for (const [label, mutate] of [
    ['createdAt=invalid', rec => { rec.record.createdAt = 'invalid' }],
    ['warning=false', rec => { rec.warning = false }],
    ['record.status=EMPTY', rec => { rec.record.status = 'EMPTY' }]
  ]) {
    const ctx = makeCtx()
    const parsed = await seedRealVerified(ctx)
    mutate(parsed)
    const mutatedRaw = JSON.stringify(parsed)
    ctx.stores.get('spool_pending_writes').set('verified', mutatedRaw)

    const reopened = await SpoolSnapTapRuntime.open(ctx)
    assert.equal(reopened.session.phase, 'SafetyStopped', label)
    assert.equal(await reopened.retryRecovery(), false, label)
    assert.equal(ctx.stores.get('spool_pending_writes').get('verified'), mutatedRaw, label)
    const allocRow = ctx.db.prepare('SELECT state, writtenAt FROM tag_allocations WHERE spoolId = ?').get(parsed.record.spoolId)
    assert.equal(allocRow.state, 'IN_FLIGHT', label)
    assert.equal(allocRow.writtenAt, null, label)
  }

  // Mutations 4..5: raw Preferences verified = false / 0
  for (const rawVal of [false, 0]) {
    const ctx = makeCtx()
    await SpoolSnapTapRuntime.open(ctx)
    ctx.stores.get('spool_pending_writes').set('verified', rawVal)
    const reopened = await SpoolSnapTapRuntime.open(ctx)
    assert.equal(reopened.session.phase, 'SafetyStopped', String(rawVal))
    assert.equal(await reopened.retryRecovery(), false, String(rawVal))
    assert.equal((await reopened.write(request(Eco.OPEN_SPOOL))).detail, 'Busy', String(rawVal))
    assert.equal(ctx.stores.get('spool_pending_writes').get('verified'), rawVal, String(rawVal))
  }

  // Mutation 6: acknowledged=true session with mismatched params.variantId MUST still isolate!
  {
    const ctx = makeCtx()
    const r = await SpoolSnapTapRuntime.open(ctx)
    const cuidSettings = { ...defaults(), tagType: 'CUID', cuidAccessMode: 'REUSABLE_8F0787' }
    const card = new FakeMifareTagIo('CUID')
    const origWrite = card.writeSingleBlock.bind(card)
    let tripped = false
    card.writeSingleBlock = async (i, b) => {
      if (!tripped && i === 4) { tripped = true; throw new Error('Tear') }
      return origWrite(i, b)
    }
    const torn = await tap(r, r.write(request(Eco.AMS_COMPATIBLE, { settings: cuidSettings })), card)
    assert.equal(torn.status, 'TearInterrupted')
    const row = ctx.db.prepare('SELECT spoolId, payload FROM write_sessions').get()
    const sess = JSON.parse(row.payload)
    sess.acknowledged = true
    sess.params.variantId = 'PLA/PLA Basic/Bambu Green' // mismatches Marine Blue parent spool!
    const badPayload = JSON.stringify(sess)
    ctx.db.prepare('UPDATE write_sessions SET payload = ? WHERE spoolId = ?').run(badPayload, row.spoolId)

    const reopened = await SpoolSnapTapRuntime.open(ctx)
    assert.equal(reopened.session.phase, 'SafetyStopped')
    assert.equal(await reopened.retryRecovery(), false)
    assert.equal(ctx.db.prepare('SELECT payload FROM write_sessions WHERE spoolId = ?').get(row.spoolId).payload, badPayload)
  }
})

test('R13 [P2]: Runtime backup distinguishes full-data unknown-ACL tag from partial-data tag', async t => {
  const { r } = await setup(t)
  const beige = catalog.variants.find(v => v.nameEn === 'Beige' && v.material === 'PLA Basic')
  const card = new FakeMifareTagIo('FUID')
  assert.equal((await tap(r, r.write(request(Eco.AMS_COMPATIBLE, { variant: beige })), card)).status, WriteStatus.Success)
  // Corrupt sector 1 trailer ACL checksum while keeping all 48 data blocks readable!
  card.blocks[7][6] = 0x00
  card.blocks[7][7] = 0x00
  card.blocks[7][8] = 0x00

  const inspected = await tap(r, r.inspect(Eco.AMS_COMPATIBLE), card)
  assert.ok(inspected)
  assert.equal(inspected.readableBlocksMask, 'FFFFFFFFFFFF')
  assert.equal(inspected.readableBlockCount, 48)
  assert.equal(inspected.completeSectorCount, 16)
  assert.equal(inspected.isPartialRead, false)
  assert.equal(inspected.hasUnknownAcl, true)
  assert.deepEqual(inspected.aclUnknownSectors, [1])
  assert.equal(inspected.sectorModes[1], 'UNKNOWN')

  const backup = await r.manage(TagAction.Backup, inspected, defaults())
  assert.equal(backup.status, WriteStatus.Success)
  assert.equal(backup.partialBackup, undefined)
  assert.equal(backup.hasUnknownAcl, true)
  const summaries = recentBackups([backup.backup])
  assert.equal(summaries[0].isPartialRead, undefined)
  assert.equal(summaries[0].hasUnknownAcl, true)
})

test('R02/R03 (#75 P1 #1): Atomic upsertPendingWipe leaves zero ghost entry when journal.put fails before Block 0 write', async t => {
  const ctx = {
    resourceManager: {
      async getRawFileContent(name) { return readFileSync(join(assets, name.replace(/^rfid\//, ''))) }
    }
  }
  t.after(() => ctx.db?.close())
  const cuidSettings = { ...defaults(), tagType: 'CUID', cuidAccessMode: 'REUSABLE_8F0787' }
  const r = await SpoolSnapTapRuntime.open(ctx)
  await r.saveSettings(cuidSettings)

  const cardA = new FakeMifareTagIo('CUID')
  const writeA = await tap(r, r.write(request(Eco.AMS_COMPATIBLE, { settings: cuidSettings })), cardA)
  assert.equal(writeA.status, WriteStatus.Success)
  const uidA = writeA.uidHex
  const inspA = await tap(r, r.inspect(Eco.AMS_COMPATIBLE), cardA)

  // Inject failure on journal.put('pending-wipes') inside beforeBlock0Write.
  const realPut = r.journal.put.bind(r.journal)
  let failOnce = true
  r.journal.put = async (k, v) => {
    if (failOnce && k === 'pending-wipes') {
      failOnce = false
      throw new Error('Preferences write failed')
    }
    return realPut(k, v)
  }
  const failedWipe = await tap(r, r.manage(TagAction.Wipe, inspA, cuidSettings), cardA)
  assert.equal(failedWipe.status, WriteStatus.Error)
  // Card A's Block 0 was NEVER written, AND memory/disk have ZERO ghost pending wipes!
  assert.equal(hex(cardA.uid), uidA)
  assert.equal(r.pendingWipeVerifications().length, 0)
  assert.equal(r.session.pendingWipeCount, 0)
  assert.equal(r.hasPendingWipeForSpool(writeA.record.spoolId), false)

  // Wiping a second unrelated CUID B cleanly must NOT persist any ghost entry for A!
  const cardB = new FakeMifareTagIo('CUID')
  const writeB = await tap(r, r.write(request(Eco.AMS_COMPATIBLE, { settings: cuidSettings })), cardB)
  const inspB = await tap(r, r.inspect(Eco.AMS_COMPATIBLE), cardB)
  const wipeB = await tap(r, r.manage(TagAction.Wipe, inspB, cuidSettings), cardB)
  assert.equal(wipeB.status, WriteStatus.Success)
  assert.equal(r.pendingWipeVerifications().length, 0)
  assert.equal(ctx.stores.get('spool_pending_writes').has('pending-wipes'), false)
  // Card A can still be emptied cleanly (no ghost block).
  assert.equal(await r.markEmpty(writeA.record.spoolId), true)
})

test('R03 + N01/N02 (#75 P1 #2): Legacy Round-2 wipe-verify migrates cleanly to RequiresManualReview, survives 2nd restart, NEVER auto-reclaims, and dismisses without mutating SQLite', async t => {
  const ctx = {
    resourceManager: {
      async getRawFileContent(name) { return readFileSync(join(assets, name.replace(/^rfid\//, ''))) }
    }
  }
  t.after(() => ctx.db?.close())
  const cuidSettings = { ...defaults(), tagType: 'CUID', cuidAccessMode: 'REUSABLE_8F0787' }
  const r0 = await SpoolSnapTapRuntime.open(ctx)
  const card = new FakeMifareTagIo('CUID')
  const writeOut = await tap(r0, r0.write(request(Eco.AMS_COMPATIBLE, { settings: cuidSettings })), card)
  assert.equal(writeOut.status, WriteStatus.Success)
  const oldUid = writeOut.uidHex

  // Seed legacy Round-2 single-entry 'wipe-verify' (hasLocalRecord: true, no spoolId/side/allocationCreatedAt).
  const legacyBlock0 = '11223344440804006263646566676869'
  ctx.stores.get('spool_pending_writes').set('wipe-verify', JSON.stringify({
    oldUidHex: oldUid,
    expectedUidHex: '11223344',
    expectedBlock0Hex: legacyBlock0,
    hasLocalRecord: true,
    createdAt: Date.now()
  }))

  // Restart #1: migrates wipe-verify -> pending-wipes as RequiresManualReview and deletes wipe-verify.
  const r1 = await SpoolSnapTapRuntime.open(ctx)
  assert.equal(r1.session.phase, 'Idle')
  assert.equal(r1.pendingWipeVerifications().length, 1)
  assert.equal(r1.pendingWipeVerifications()[0].phase, 'RequiresManualReview')
  assert.equal(ctx.stores.get('spool_pending_writes').has('wipe-verify'), false)
  assert.equal(ctx.stores.get('spool_pending_writes').has('pending-wipes'), true)

  // Restart #2: MUST load migrated legacy entry cleanly (NEVER brick into SafetyStopped!).
  const r2 = await SpoolSnapTapRuntime.open(ctx)
  assert.equal(r2.session.phase, 'Idle')
  assert.equal(r2.pendingWipeVerifications().length, 1)
  assert.equal(r2.pendingWipeVerifications()[0].phase, 'RequiresManualReview')
  assert.equal(await r2.retryRecovery(), true)
  assert.equal(r2.session.phase, 'Idle')

  // Attempting verifyPendingWipe or retryPendingWipeLedger MUST NEVER auto-reclaim any legacy entry!
  const verifyRes = await r2.verifyPendingWipe()
  assert.equal(verifyRes.status, WriteStatus.Error)
  const retryRes = await r2.retryPendingWipeLedger()
  assert.equal(retryRes.status, WriteStatus.Error)
  assert.equal((await r2.ledger())[0].status, 'ACTIVE')
  assert.equal(r2.pendingWipeVerifications().length, 1)

  // Explicit dismissLegacyPendingWipe removes ONLY the reminder without mutating SQLite!
  const legacyOpId = r2.pendingWipeVerifications()[0].operationId
  assert.equal(await r2.dismissLegacyPendingWipe('nonexistent-op'), false)
  assert.equal(await r2.dismissLegacyPendingWipe(legacyOpId), true)
  assert.equal(r2.pendingWipeVerifications().length, 0)
  assert.equal((await r2.ledger())[0].status, 'ACTIVE')
})

test('R05 (#75 P1 #3): Upgrade PUT_FAIL clears isolation & statusNotice after Sector 0 recovery (unblocking abandonSession) and tear upgrade PUT_FAIL restarts locked & recoverable', async t => {
  const cuidSettings = { ...defaults(), tagType: 'CUID', cuidAccessMode: 'REUSABLE_8F0787' }
  const green = catalog.variants.find(v => v.nameEn === 'Bambu Green' && v.material === 'PLA Basic')

  const makeCtx = () => {
    const ctx = {
      resourceManager: {
        async getRawFileContent(name) { return readFileSync(join(assets, name.replace(/^rfid\//, ''))) }
      }
    }
    t.after(() => ctx.db?.close())
    return ctx
  }

  // 1. Direct upgrade PUT_FAIL -> recoverSector0Rollback() succeeds -> clears isolated & statusNotice so abandonSession() works cleanly!
  {
    const ctx = makeCtx()
    const r = await SpoolSnapTapRuntime.open(ctx)
    const fuid = new FakeMifareTagIo('FUID')
    await tap(r, r.write(request(Eco.AMS_COMPATIBLE, { variant: marine })), fuid)
    const prompt = await tap(r, r.write(request(Eco.AMS_COMPATIBLE, { variant: green, settings: cuidSettings })), fuid)
    const realPut = r.journal.put.bind(r.journal)
    let recoveryPutCount = 0
    r.journal.put = async (k, v) => {
      if (k.startsWith('sector0-recovery-') && ++recoveryPutCount >= 2) throw new Error('Disk full on upgrade')
      return realPut(k, v)
    }
    fuid.failRestore = true
    await tap(r, r.write(request(Eco.AMS_COMPATIBLE, {
      variant: green, settings: cuidSettings, confirmedUid: prompt.uidHex
    })), fuid)
    assert.equal(r.session.phase, 'SafetyStopped')
    assert.equal(await r.abandonSession(r.session.sessionId), false)

    // Restore Sector 0 -> isolation & stale hardware statusNotice clear, user can now cleanly abandon the unreleased IN_FLIGHT session!
    fuid.failRestore = false
    r.journal.put = realPut
    assert.equal((await tap(r, r.recoverSector0Rollback(), fuid)).status, WriteStatus.Success)
    assert.equal(r.session.rollbackRecoveryUid, '')
    assert.equal(r.session.statusNotice, '')
    assert.equal(r.session.phase, 'SafetyStopped')
    assert.equal(await r.abandonSession(r.session.sessionId), true)
    assert.equal(r.session.phase, 'Idle')
  }

  // 2. Tear-resume upgrade PUT_FAIL -> clears resumeUids & saves SafetyStopped so restart lands in SafetyStopped + durable PreUnlockIntent!
  {
    const ctx = makeCtx()
    const r = await SpoolSnapTapRuntime.open(ctx)
    const fuid = new FakeMifareTagIo('FUID')
    const init = await tap(r, r.write(request(Eco.AMS_COMPATIBLE, { variant: marine })), fuid)
    const prompt = await tap(r, r.write(request(Eco.AMS_COMPATIBLE, { variant: green, settings: cuidSettings })), fuid)
    const origWrite = fuid.writeSingleBlock.bind(fuid)
    let tearOnce = true
    fuid.writeSingleBlock = async (i, b) => {
      if (tearOnce && i === 3) { tearOnce = false; throw new Error('Block 3 tear') }
      return origWrite(i, b)
    }
    const torn = await tap(r, r.write(request(Eco.AMS_COMPATIBLE, {
      variant: green, settings: cuidSettings, confirmedUid: prompt.uidHex
    })), fuid)
    assert.equal(torn.status, 'TearInterrupted')
    assert.equal(r.session.phase, 'AwaitingRetapSameTag')

    fuid.writeSingleBlock = origWrite
    const realPut = r.journal.put.bind(r.journal)
    let tap2RecoveryPuts = 0
    r.journal.put = async (k, v) => {
      if (k.startsWith('sector0-recovery-') && ++tap2RecoveryPuts >= 2) throw new Error('Disk full on tear upgrade')
      return realPut(k, v)
    }
    fuid.failRestore = true
    const resumeFail = await tap(r, r.write(request(Eco.AMS_COMPATIBLE, {
      variant: green, settings: cuidSettings
    })), fuid)
    assert.equal(resumeFail.status, WriteStatus.ReadOnlyBlock0RollbackFailed)
    assert.equal(r.session.phase, 'SafetyStopped')

    const reopened = await SpoolSnapTapRuntime.open(ctx)
    assert.equal(reopened.session.phase, 'SafetyStopped')
    assert.equal(reopened.session.rollbackRecoveryUid, init.uidHex)
    assert.equal(await reopened.abandonSession(reopened.session.sessionId), false)
    assert.equal((await reopened.write(request(Eco.AMS_COMPATIBLE, { variant: green, settings: cuidSettings }))).detail, 'Busy')
    fuid.failRestore = false
    assert.equal((await tap(reopened, reopened.recoverSector0Rollback(), fuid)).status, WriteStatus.Success)
    assert.equal(AccessBits.mode(fuid.blocks[3]), AccessBitMode.BAMBU_ORIGINAL_878787)
  }
})

// ==================== Round-4 Final Surgical Hardening Wave Regression Tests (N01–N04, R05, R09, R11, Line 126) ====================

test('N01 [P0]: Legacy unbound wipe-verify NEVER auto-reclaims a later FUID-in-CUID-mode or CUID-in-CUID-mode allocation (same-ms & +1ms)', async t => {
  const jeansBlue = catalog.variants.find(v => v.nameEn === 'Jeans Blue' && v.material === 'PLA-CF')
  assert.equal(jeansBlue.dumps.length, 1)
  const cuidSettings = { ...defaults(), tagType: 'CUID', cuidAccessMode: 'REUSABLE_8F0787' }
  const fuidSettings = { ...defaults(), tagType: 'FUID' }
  const legacyBlock0 = '11223344440804006263646566676869'

  for (const scenario of [
    { label: 'FUID written in CUID mode (+1ms)', cardBKind: 'FUID', settingsB: cuidSettings, delayMs: 1 },
    { label: 'FUID written in CUID mode (same-ms)', cardBKind: 'FUID', settingsB: cuidSettings, delayMs: 0 },
    { label: 'CUID written in CUID mode (+1ms)', cardBKind: 'CUID', settingsB: cuidSettings, delayMs: 1 },
    { label: 'FUID written in FUID mode (control)', cardBKind: 'FUID', settingsB: fuidSettings, delayMs: 1 }
  ]) {
    const ctx = {
      resourceManager: {
        async getRawFileContent(name) { return readFileSync(join(assets, name.replace(/^rfid\//, ''))) }
      }
    }
    t.after(() => ctx.db?.close())
    const r0 = await SpoolSnapTapRuntime.open(ctx)
    const cardA = new FakeMifareTagIo('CUID')
    const writeA = await tap(r0, r0.write(request(Eco.AMS_COMPATIBLE, { variant: jeansBlue, settings: cuidSettings })), cardA)
    assert.equal(writeA.status, WriteStatus.Success, scenario.label)
    const uidA = writeA.uidHex

    // Wipe card A with legacy fixed 11223344 header to simulate old app version post-switch RF drop.
    const wipedA = await CuidWipeEngine.wipeToBlank(cardA, { targetUidHex: '11223344' })
    assert.equal(wipedA.status, WriteStatus.Success, scenario.label)

    // Pre-migration history: old runtime emptied A and wrote B holding the sole UID.
    assert.equal(await r0.markEmpty(writeA.record.spoolId), true, scenario.label)
    const legacyTs = Date.now()
    if (scenario.delayMs > 0) await new Promise(resolve => setTimeout(resolve, 2))
    const cardB = new FakeMifareTagIo(scenario.cardBKind)
    const writeB = await tap(r0, r0.write(request(Eco.AMS_COMPATIBLE, { variant: jeansBlue, settings: scenario.settingsB })), cardB)
    assert.equal(writeB.status, WriteStatus.Success, scenario.label)
    assert.equal(writeB.uidHex, uidA, scenario.label)

    // Seed legacy single-entry wipe-verify (missing spoolId/side/allocationCreatedAt, fixed 11223344) + wipe-oldUid.
    ctx.stores.get('spool_pending_writes').set('wipe-verify', JSON.stringify({
      oldUidHex: uidA,
      expectedUidHex: '11223344',
      expectedBlock0Hex: legacyBlock0,
      hasLocalRecord: true,
      createdAt: legacyTs
    }))
    ctx.stores.get('spool_pending_writes').set('wipe-' + uidA, true)

    // Restart #1 & Restart #2: migrates to RequiresManualReview and never bricks.
    const r1 = await SpoolSnapTapRuntime.open(ctx)
    assert.equal(r1.session.phase, 'Idle', scenario.label)
    assert.equal(r1.pendingWipeVerifications()[0].phase, 'RequiresManualReview', scenario.label)
    const r2 = await SpoolSnapTapRuntime.open(ctx)
    assert.equal(r2.session.phase, 'Idle', scenario.label)
    assert.equal(await r2.retryRecovery(), true, scenario.label)
    assert.equal(r2.pendingWipeVerifications()[0].phase, 'RequiresManualReview', scenario.label)

    // Tapping genuinely wiped A to verifyPendingWipe MUST NOT reclaim B!
    const vRes = await r2.verifyPendingWipe()
    assert.equal(vRes.status, WriteStatus.Error, scenario.label)
    const lRes = await r2.retryPendingWipeLedger()
    assert.equal(lRes.status, WriteStatus.Error, scenario.label)
    const allocStates = ctx.db.prepare('SELECT state FROM tag_allocations ORDER BY rowid').all().map(x => x.state)
    assert.deepEqual(allocStates, ['RECLAIMED', 'WRITTEN'], scenario.label)

    // Writing FUID C MUST fail EXHAUSTED with 0 writes on C!
    const cardC = new FakeMifareTagIo('FUID')
    const uidCBefore = hex(cardC.uid)
    const writeC = await tap(r2, r2.write(request(Eco.AMS_COMPATIBLE, { variant: jeansBlue, settings: fuidSettings })), cardC)
    assert.equal(writeC.status, WriteStatus.Error, scenario.label)
    assert.match(writeC.detail, /EXHAUSTED/, scenario.label)
    assert.equal(cardC.writes.length, 0, scenario.label)
    assert.equal(hex(cardC.uid), uidCBefore, scenario.label)

    // Dismissing the legacy notice clears ONLY the reminder; B MUST stay WRITTEN and C MUST STILL get EXHAUSTED!
    const opId = r2.pendingWipeVerifications()[0].operationId
    assert.equal(await r2.dismissLegacyPendingWipe(opId), true, scenario.label)
    assert.equal(r2.pendingWipeVerifications().length, 0, scenario.label)
    assert.deepEqual(ctx.db.prepare('SELECT state FROM tag_allocations ORDER BY rowid').all().map(x => x.state),
      ['RECLAIMED', 'WRITTEN'], scenario.label)
    const writeC2 = await tap(r2, r2.write(request(Eco.AMS_COMPATIBLE, { variant: jeansBlue, settings: fuidSettings })), cardC)
    assert.equal(writeC2.status, WriteStatus.Error, scenario.label)
    assert.match(writeC2.detail, /EXHAUSTED/, scenario.label)
  }
})

test('N02 [P1]: Unrelated old 11223344 blank card NEVER verifies or reclaims an unswitched original card after legacy migration', async t => {
  const jeansBlue = catalog.variants.find(v => v.nameEn === 'Jeans Blue' && v.material === 'PLA-CF')
  const cuidSettings = { ...defaults(), tagType: 'CUID', cuidAccessMode: 'REUSABLE_8F0787' }
  const fuidSettings = { ...defaults(), tagType: 'FUID' }
  const legacyBlock0 = '11223344440804006263646566676869'

  const ctx = {
    resourceManager: {
      async getRawFileContent(name) { return readFileSync(join(assets, name.replace(/^rfid\//, ''))) }
    }
  }
  t.after(() => ctx.db?.close())
  const r0 = await SpoolSnapTapRuntime.open(ctx)
  const cardA = new FakeMifareTagIo('CUID')
  const writeA = await tap(r0, r0.write(request(Eco.AMS_COMPATIBLE, { variant: jeansBlue, settings: cuidSettings })), cardA)
  assert.equal(writeA.status, WriteStatus.Success)
  const uidA = writeA.uidHex

  // Card A's Block 0 never switched (still reports uidA), but legacy wipe-verify expected 11223344.
  ctx.stores.get('spool_pending_writes').set('wipe-verify', JSON.stringify({
    oldUidHex: uidA,
    expectedUidHex: '11223344',
    expectedBlock0Hex: legacyBlock0,
    hasLocalRecord: true,
    createdAt: Date.now()
  }))

  // Two restarts to migrate and reload.
  await SpoolSnapTapRuntime.open(ctx)
  const r2 = await SpoolSnapTapRuntime.open(ctx)
  assert.equal(r2.pendingWipeVerifications().length, 1)
  assert.equal(r2.pendingWipeVerifications()[0].phase, 'RequiresManualReview')

  // Unrelated blank card holding legacy 11223344 header MUST NOT reclaim A!
  const unrelatedBlank = new FakeMifareTagIo('CUID')
  unrelatedBlank.blocks[0].set(bytes(legacyBlock0), 0)
  const verifyRes = await r2.verifyPendingWipe()
  assert.equal(verifyRes.status, WriteStatus.Error)
  assert.equal(hex(cardA.uid), uidA)
  const allocA = ctx.db.prepare('SELECT state FROM tag_allocations WHERE spoolId = ?').get(writeA.record.spoolId)
  assert.equal(allocA.state, 'WRITTEN')

  // Subsequent FUID write MUST fail EXHAUSTED (no duplicate UID burned!).
  const cardC = new FakeMifareTagIo('FUID')
  const writeC = await tap(r2, r2.write(request(Eco.AMS_COMPATIBLE, { variant: jeansBlue, settings: fuidSettings })), cardC)
  assert.equal(writeC.status, WriteStatus.Error)
  assert.match(writeC.detail, /EXHAUSTED/)
  assert.equal(cardC.writes.length, 0)
})

test('R05 [P1] Comprehensive WAL Matrix: pre-unlock put/flush fail (0 RF writes), post-unlock upgrade put fail across dual-side-2 direct/tear & management wipe, and delete-fail verify', async t => {
  const cuidSettings = { ...defaults(), tagType: 'CUID', cuidAccessMode: 'REUSABLE_8F0787' }
  const green = catalog.variants.find(v => v.nameEn === 'Bambu Green' && v.material === 'PLA Basic')
  const makeCtx = () => {
    const ctx = {
      resourceManager: {
        async getRawFileContent(name) { return readFileSync(join(assets, name.replace(/^rfid\//, ''))) }
      }
    }
    t.after(() => ctx.db?.close())
    return ctx
  }

  // 1. Pre-unlock flush fail on direct write AND management wipe -> 0 RF writes, ACL stays 878787, 0 ghost recovery keys on reopen!
  for (const op of ['write', 'wipe']) {
    const ctx = makeCtx()
    const r = await SpoolSnapTapRuntime.open(ctx)
    const origCuidSettings = { ...defaults(), tagType: 'CUID', cuidAccessMode: 'ORIGINAL_878787' }
    await r.saveSettings(cuidSettings)
    const fuid = new FakeMifareTagIo('FUID')
    const init = await tap(r, r.write(request(Eco.AMS_COMPATIBLE, {
      variant: marine, settings: op === 'wipe' ? origCuidSettings : defaults()
    })), fuid)
    assert.equal(AccessBits.mode(fuid.blocks[3]), AccessBitMode.BAMBU_ORIGINAL_878787, op)
    let prompt
    let insp
    if (op === 'write') {
      prompt = await tap(r, r.write(request(Eco.AMS_COMPATIBLE, { variant: green, settings: cuidSettings })), fuid)
    } else {
      insp = await tap(r, r.inspect(Eco.AMS_COMPATIBLE), fuid)
      assert.equal(insp.canWipeCuid, true, op)
    }
    const writesBefore = fuid.writes.length
    const realFlush = r.journal.flush.bind(r.journal)
    let failOnRecoveryFlush = false
    let recoveryPutCount = 0
    const realPut = r.journal.put.bind(r.journal)
    r.journal.put = async (k, v) => {
      if (k.startsWith('sector0-recovery-')) {
        recoveryPutCount++
        failOnRecoveryFlush = true
      }
      return realPut(k, v)
    }
    r.journal.flush = async () => {
      if (failOnRecoveryFlush) {
        failOnRecoveryFlush = false
        throw new Error('Flush failed before unlock')
      }
      return realFlush()
    }
    fuid.failRestore = true
    const out = op === 'write'
      ? await tap(r, r.write(request(Eco.AMS_COMPATIBLE, { variant: green, settings: cuidSettings, confirmedUid: prompt.uidHex })), fuid)
      : await tap(r, r.manage(TagAction.Wipe, insp, cuidSettings), fuid)
    assert.equal(recoveryPutCount, 1, op)
    assert.equal(out.status, WriteStatus.Error, op)
    assert.equal(fuid.writes.length, writesBefore, op)
    assert.equal(AccessBits.mode(fuid.blocks[3]), AccessBitMode.BAMBU_ORIGINAL_878787, op)
    assert.equal(ctx.stores.get('spool_pending_writes').has('sector0-recovery-' + init.uidHex), false, op)
    const reopened = await SpoolSnapTapRuntime.open(ctx)
    assert.equal(reopened.session.phase, 'Idle', op)
  }

  // 2. Management wipe: PreUnlockIntent succeeds, rollback fails, upgrade put throws ->
  // stays locked in memory (surviving retryRecovery) AND across restart (AwaitingRollbackRecovery, NOT Idle!), then restores 878787!
  {
    const ctx = makeCtx()
    const r = await SpoolSnapTapRuntime.open(ctx)
    const origCuidSettings = { ...defaults(), tagType: 'CUID', cuidAccessMode: 'ORIGINAL_878787' }
    await r.saveSettings(cuidSettings)
    const fuid = new FakeMifareTagIo('FUID')
    const init = await tap(r, r.write(request(Eco.AMS_COMPATIBLE, { variant: marine, settings: origCuidSettings })), fuid)
    assert.equal(AccessBits.mode(fuid.blocks[3]), AccessBitMode.BAMBU_ORIGINAL_878787)
    const insp = await tap(r, r.inspect(Eco.AMS_COMPATIBLE), fuid)
    assert.equal(insp.canWipeCuid, true)
    const realPut = r.journal.put.bind(r.journal)
    let recPuts = 0
    r.journal.put = async (k, v) => {
      if (k.startsWith('sector0-recovery-') && ++recPuts >= 2) throw new Error('Disk full on wipe rollback upgrade')
      return realPut(k, v)
    }
    fuid.failRestore = true
    const out = await tap(r, r.manage(TagAction.Wipe, insp, cuidSettings), fuid)
    assert.equal(recPuts, 2)
    assert.equal(out.status, WriteStatus.ReadOnlyBlock0RollbackFailed)
    assert.equal(r.session.phase, 'SafetyStopped')
    assert.equal(r.session.rollbackRecoveryUid, init.uidHex)
    assert.equal(AccessBits.mode(fuid.blocks[3]), AccessBitMode.FACTORY_BLANK_FF0780)
    // retryRecovery() in same process preserves in-memory recovery and transitions to AwaitingRollbackRecovery!
    assert.equal(await r.retryRecovery(), true)
    assert.equal(r.session.phase, 'AwaitingRollbackRecovery')
    assert.equal(r.session.rollbackRecoveryUid, init.uidHex)
    // Restart MUST NOT land in Idle — durable PreUnlockIntent locks writes & wipes until Sector 0 is restored!
    const reopened = await SpoolSnapTapRuntime.open(ctx)
    assert.equal(reopened.session.phase, 'AwaitingRollbackRecovery')
    assert.equal(reopened.session.rollbackRecoveryUid, init.uidHex)
    assert.equal((await reopened.write(request(Eco.OPEN_SPOOL))).detail, 'Busy')
    fuid.failRestore = false
    assert.equal((await tap(reopened, reopened.recoverSector0Rollback(), fuid)).status, WriteStatus.Success)
    assert.equal(AccessBits.mode(fuid.blocks[3]), AccessBitMode.BAMBU_ORIGINAL_878787)
    assert.equal(reopened.session.phase, 'Idle')
  }

  // 3. Dual-tag side 2 direct AND tear-resume post-unlock upgrade put fail -> durable across restart & recoverable!
  for (const tearFirst of [false, true]) {
    const ctx = makeCtx()
    const r = await SpoolSnapTapRuntime.open(ctx)
    const s1Card = new FakeMifareTagIo('CUID')
    const fuid = new FakeMifareTagIo('FUID')
    const init = await tap(r, r.write(request(Eco.AMS_COMPATIBLE, { variant: marine })), fuid)
    const s1 = await tap(r, r.write(request(Eco.AMS_COMPATIBLE, {
      variant: green, settings: cuidSettings, dualTagCount: 2, tagIndex: 1
    })), s1Card)
    assert.equal(s1.status, WriteStatus.Success)
    const prompt = await tap(r, r.write(request(Eco.AMS_COMPATIBLE, {
      variant: green, settings: cuidSettings, dualTagCount: 2, tagIndex: 2, previousUid: s1.uidHex
    })), fuid)
    assert.equal(prompt.status, WriteStatus.RequiresOverwriteConfirmation)

    if (tearFirst) {
      const origW = fuid.writeSingleBlock.bind(fuid)
      let once = true
      fuid.writeSingleBlock = async (i, b) => {
        if (once && i === 3) { once = false; throw new Error('Side 2 block 3 tear') }
        return origW(i, b)
      }
      const torn = await tap(r, r.write(request(Eco.AMS_COMPATIBLE, {
        variant: green, settings: cuidSettings, dualTagCount: 2, tagIndex: 2,
        previousUid: s1.uidHex, confirmedUid: prompt.uidHex
      })), fuid)
      assert.equal(torn.status, 'TearInterrupted')
      fuid.writeSingleBlock = origW
    }

    const realPut = r.journal.put.bind(r.journal)
    let recPuts = 0
    r.journal.put = async (k, v) => {
      if (k.startsWith('sector0-recovery-') && ++recPuts >= 2) throw new Error('Disk full side 2 upgrade')
      return realPut(k, v)
    }
    fuid.failRestore = true
    const req2 = tearFirst
      ? request(Eco.AMS_COMPATIBLE, { variant: green, settings: cuidSettings, dualTagCount: 2, tagIndex: 2, previousUid: s1.uidHex })
      : request(Eco.AMS_COMPATIBLE, { variant: green, settings: cuidSettings, dualTagCount: 2, tagIndex: 2, previousUid: s1.uidHex, confirmedUid: prompt.uidHex })
    const failedOut = await tap(r, r.write(req2), fuid)
    assert.equal(failedOut.status, WriteStatus.ReadOnlyBlock0RollbackFailed)
    assert.equal(r.session.phase, 'SafetyStopped')

    const reopened = await SpoolSnapTapRuntime.open(ctx)
    assert.equal(reopened.session.phase, 'SafetyStopped')
    assert.equal(reopened.session.rollbackRecoveryUid, init.uidHex)
    assert.equal(await reopened.abandonSession(reopened.session.sessionId), false)
    assert.equal((await reopened.write(request(Eco.OPEN_SPOOL))).detail, 'Busy')
    fuid.failRestore = false
    assert.equal((await tap(reopened, reopened.recoverSector0Rollback(), fuid)).status, WriteStatus.Success)
    assert.equal(AccessBits.mode(fuid.blocks[3]), AccessBitMode.BAMBU_ORIGINAL_878787)
    assert.equal(reopened.session.statusNotice, '')
    assert.equal(await reopened.abandonSession(reopened.session.sessionId), true)
    assert.equal(reopened.session.phase, 'Idle')
  }

  // 4A. Safe rollback where delete('sector0-recovery-*') fails -> writes Retired tombstone -> restart cleans up to Idle!
  // 4B. Hard power-cut leaving raw PreUnlockIntent on disk while card is already 878787 -> restart verifies with 0 RF writes and clears!
  {
    const ctx = makeCtx()
    const r = await SpoolSnapTapRuntime.open(ctx)
    const fuid = new FakeMifareTagIo('FUID')
    const init = await tap(r, r.write(request(Eco.AMS_COMPATIBLE, { variant: marine })), fuid)
    const prompt = await tap(r, r.write(request(Eco.AMS_COMPATIBLE, { variant: green, settings: cuidSettings })), fuid)
    const realDel = r.journal.delete.bind(r.journal)
    r.journal.delete = async k => {
      if (k.startsWith('sector0-recovery-')) throw new Error('Delete failed')
      return realDel(k)
    }
    const aborted = await tap(r, r.write(request(Eco.AMS_COMPATIBLE, {
      variant: green, settings: cuidSettings, confirmedUid: prompt.uidHex
    })), fuid)
    assert.equal(aborted.status, WriteStatus.ReadOnlyBlock0AbortedSafely)
    const recKey = 'sector0-recovery-' + init.uidHex
    assert.equal(JSON.parse(ctx.stores.get('spool_pending_writes').get(recKey)).state, 'Retired')

    const reopened = await SpoolSnapTapRuntime.open(ctx)
    assert.equal(reopened.session.phase, 'Idle')
    assert.equal(ctx.stores.get('spool_pending_writes').has(recKey), false)

    // Simulate hard power-cut leaving raw PreUnlockIntent on disk when physical card is already restored to 878787.
    ctx.stores.get('spool_pending_writes').set(recKey, JSON.stringify({
      uidHex: init.uidHex, accessMode: AccessBitMode.BAMBU_ORIGINAL_878787, gpb: 105,
      state: 'PreUnlockIntent', createdAt: Date.now() + 1000
    }))
    const reopenedCut = await SpoolSnapTapRuntime.open(ctx)
    assert.equal(reopenedCut.session.phase, 'AwaitingRollbackRecovery')
    const writesBefore = fuid.writes.length
    assert.equal((await tap(reopenedCut, reopenedCut.recoverSector0Rollback(), fuid)).status, WriteStatus.Success)
    assert.equal(fuid.writes.length, writesBefore) // 0 RF writes needed!
    assert.equal(reopenedCut.session.phase, 'Idle')
  }
})

test('R09 [P1] Extended: Same-process ledger() replay validates persisted verified BEFORE SQLite mutation, and cold-start rejects 0.5, 1e70, accessMode=BROKEN, and acknowledged+tagType mismatch', async t => {
  const makeCtx = () => {
    const ctx = {
      resourceManager: {
        async getRawFileContent(name) { return readFileSync(join(assets, name.replace(/^rfid\//, ''))) }
      }
    }
    t.after(() => ctx.db?.close())
    return ctx
  }

  const seedSameProcess = async () => {
    const ctx = makeCtx()
    const r = await SpoolSnapTapRuntime.open(ctx)
    const origMark = r.repository.markTagWritten.bind(r.repository)
    r.repository.markTagWritten = async () => false
    const card = new FakeMifareTagIo('FUID')
    const out = await tap(r, r.write(request(Eco.AMS_COMPATIBLE)), card)
    assert.equal(out.status, WriteStatus.WrittenLedgerFailed)
    r.repository.markTagWritten = origMark
    const raw = ctx.stores.get('spool_pending_writes').get('verified')
    return { ctx, r, parsed: JSON.parse(raw) }
  }

  // 1. Same-process mutations before calling r.ledger() (WITHOUT restarting r!) -> 0 SQLite changes, SafetyStopped, raw preserved!
  for (const [label, applyMutation] of [
    ['same-proc createdAt=invalid', (store, rec) => { rec.record.createdAt = 'invalid'; const s = JSON.stringify(rec); store.set('verified', s); return s }],
    ['same-proc warning=false', (store, rec) => { rec.warning = false; const s = JSON.stringify(rec); store.set('verified', s); return s }],
    ['same-proc status=EMPTY', (store, rec) => { rec.record.status = 'EMPTY'; const s = JSON.stringify(rec); store.set('verified', s); return s }],
    ['same-proc {broken', (store) => { store.set('verified', '{broken'); return '{broken' }],
    ['same-proc createdAt=0.5', (store, rec) => { rec.record.createdAt = 0.5; const s = JSON.stringify(rec); store.set('verified', s); return s }],
    ['same-proc createdAt=1e70', (store, rec) => { rec.record.createdAt = 1e70; const s = JSON.stringify(rec); store.set('verified', s); return s }],
    ['same-proc accessMode=BROKEN', (store, rec) => { rec.record.accessMode = 'BROKEN'; const s = JSON.stringify(rec); store.set('verified', s); return s }]
  ]) {
    const { ctx, r, parsed } = await seedSameProcess()
    const store = ctx.stores.get('spool_pending_writes')
    const expectedRaw = applyMutation(store, parsed)
    await r.ledger()
    assert.equal(r.session.phase, 'SafetyStopped', label)
    assert.equal(store.get('verified'), expectedRaw, label)
    assert.equal(await r.retryRecovery(), false, label)
    const allocRow = ctx.db.prepare('SELECT state, writtenAt FROM tag_allocations WHERE spoolId = ?').get(parsed.record.spoolId)
    assert.equal(allocRow.state, 'IN_FLIGHT', label)
    assert.equal(allocRow.writtenAt, null, label)
  }

  // 2. Cold-start extended receipt mutations: createdAt=0.5, createdAt=1e70, accessMode='BROKEN'.
  for (const [label, mutate] of [
    ['cold createdAt=0.5', rec => { rec.record.createdAt = 0.5 }],
    ['cold createdAt=1e70', rec => { rec.record.createdAt = 1e70 }],
    ['cold accessMode=BROKEN', rec => { rec.record.accessMode = 'BROKEN' }]
  ]) {
    const { ctx, parsed } = await seedSameProcess()
    mutate(parsed)
    const mutatedRaw = JSON.stringify(parsed)
    ctx.stores.get('spool_pending_writes').set('verified', mutatedRaw)
    const reopened = await SpoolSnapTapRuntime.open(ctx)
    assert.equal(reopened.session.phase, 'SafetyStopped', label)
    assert.equal(await reopened.retryRecovery(), false, label)
    assert.equal(ctx.stores.get('spool_pending_writes').get('verified'), mutatedRaw, label)
    const allocRow = ctx.db.prepare('SELECT state, writtenAt FROM tag_allocations WHERE spoolId = ?').get(parsed.record.spoolId)
    assert.equal(allocRow.state, 'IN_FLIGHT', label)
    assert.equal(allocRow.writtenAt, null, label)
  }

  // 3. Cold-start acknowledged=true TEAR_PENDING session with mismatched params.tagType -> SafetyStopped, retryRecovery=false!
  {
    const ctx = makeCtx()
    const r = await SpoolSnapTapRuntime.open(ctx)
    const cuidSettings = { ...defaults(), tagType: 'CUID', cuidAccessMode: 'REUSABLE_8F0787' }
    const card = new FakeMifareTagIo('CUID')
    const origW = card.writeSingleBlock.bind(card)
    let once = true
    card.writeSingleBlock = async (i, b) => {
      if (once && i === 4) { once = false; throw new Error('Tear') }
      return origW(i, b)
    }
    const torn = await tap(r, r.write(request(Eco.AMS_COMPATIBLE, { settings: cuidSettings })), card)
    assert.equal(torn.status, 'TearInterrupted')
    const row = ctx.db.prepare('SELECT spoolId, payload FROM write_sessions').get()
    const sess = JSON.parse(row.payload)
    sess.acknowledged = true
    sess.params.tagType = 'FUID' // parent spool_details.tagType is 'CUID'!
    const badPayload = JSON.stringify(sess)
    ctx.db.prepare('UPDATE write_sessions SET payload = ? WHERE spoolId = ?').run(badPayload, row.spoolId)

    const reopened = await SpoolSnapTapRuntime.open(ctx)
    assert.equal(reopened.session.phase, 'SafetyStopped')
    assert.equal(await reopened.retryRecovery(), false)
    assert.equal(ctx.db.prepare('SELECT payload FROM write_sessions WHERE spoolId = ?').get(row.spoolId).payload, badPayload)
  }
})

test('R11 [P2]: Dual-tag side 2 recovery after put upgrade fail / release throw / release false clears stale ReadOnlyBlock0RollbackFailed statusNotice', async t => {
  const cuidSettings = { ...defaults(), tagType: 'CUID', cuidAccessMode: 'REUSABLE_8F0787' }
  const green = catalog.variants.find(v => v.nameEn === 'Bambu Green' && v.material === 'PLA Basic')

  for (const fault of ['upgradePutFail', 'releaseThrow', 'releaseFalse']) {
    const ctx = {
      resourceManager: {
        async getRawFileContent(name) { return readFileSync(join(assets, name.replace(/^rfid\//, ''))) }
      }
    }
    t.after(() => ctx.db?.close())
    const r = await SpoolSnapTapRuntime.open(ctx)
    const s1Card = new FakeMifareTagIo('CUID')
    const fuid = new FakeMifareTagIo('FUID')
    await tap(r, r.write(request(Eco.AMS_COMPATIBLE, { variant: marine })), fuid)
    const s1 = await tap(r, r.write(request(Eco.AMS_COMPATIBLE, {
      variant: green, settings: cuidSettings, dualTagCount: 2, tagIndex: 1
    })), s1Card)
    const prompt = await tap(r, r.write(request(Eco.AMS_COMPATIBLE, {
      variant: green, settings: cuidSettings, dualTagCount: 2, tagIndex: 2, previousUid: s1.uidHex
    })), fuid)

    const realPut = r.journal.put.bind(r.journal)
    if (fault === 'upgradePutFail') {
      let puts = 0
      r.journal.put = async (k, v) => {
        if (k.startsWith('sector0-recovery-') && ++puts >= 2) throw new Error('Disk full')
        return realPut(k, v)
      }
    } else if (fault === 'releaseThrow') {
      r.repository.releaseUnburnedInFlight = async () => { throw new Error('RDB lock') }
    } else {
      r.repository.releaseUnburnedInFlight = async () => false
    }

    fuid.failRestore = true
    const out = await tap(r, r.write(request(Eco.AMS_COMPATIBLE, {
      variant: green, settings: cuidSettings, dualTagCount: 2, tagIndex: 2,
      previousUid: s1.uidHex, confirmedUid: prompt.uidHex
    })), fuid)
    assert.equal(out.status, WriteStatus.ReadOnlyBlock0RollbackFailed, fault)
    assert.equal(r.session.phase, 'SafetyStopped', fault)
    assert.equal(r.session.statusNotice, WriteStatus.ReadOnlyBlock0RollbackFailed, fault)

    // Restore Sector 0 in the SAME process -> hardware is recovered, statusNotice MUST be cleared (not ReadOnlyBlock0RollbackFailed)!
    fuid.failRestore = false
    r.journal.put = realPut
    const rec = await tap(r, r.recoverSector0Rollback(), fuid)
    assert.equal(rec.status, WriteStatus.Success, fault)
    assert.equal(AccessBits.mode(fuid.blocks[3]), AccessBitMode.BAMBU_ORIGINAL_878787, fault)
    assert.equal(r.session.rollbackRecoveryUid, '', fault)
    assert.equal(r.session.phase, 'SafetyStopped', fault)
    assert.equal(r.session.statusNotice, '', fault)
    assert.equal(await r.abandonSession(r.session.sessionId), true, fault)
    assert.equal(r.session.phase, 'Idle', fault)
  }
})

test('N03 [P2]: Re-wiping same card cleanly supersedes stale pending wipe (preserving independent card B) and flush() failure rolls back Preferences cache', async t => {
  const cuidSettings = { ...defaults(), tagType: 'CUID', cuidAccessMode: 'REUSABLE_8F0787' }
  const green = catalog.variants.find(v => v.nameEn === 'Bambu Green' && v.material === 'PLA Basic')

  // 1. Re-wipe cleanup preserving independent pending wipe for card B across restart.
  {
    const ctx = {
      resourceManager: {
        async getRawFileContent(name) { return readFileSync(join(assets, name.replace(/^rfid\//, ''))) }
      }
    }
    t.after(() => ctx.db?.close())
    const r = await SpoolSnapTapRuntime.open(ctx)
    await r.saveSettings(cuidSettings)

    const cardA = new FakeMifareTagIo('CUID')
    const writeA = await tap(r, r.write(request(Eco.AMS_COMPATIBLE, { variant: marine, settings: cuidSettings })), cardA)
    const uidA = writeA.uidHex
    const cardB = new FakeMifareTagIo('CUID')
    const writeB = await tap(r, r.write(request(Eco.AMS_COMPATIBLE, { variant: green, settings: cuidSettings })), cardB)
    const uidB = writeB.uidHex

    // Wipe A: ACK Block 0 without committing flash + auth drops after Block 0 -> WipeVerificationPending, cardA keeps uidA!
    const inspA1 = await tap(r, r.inspect(Eco.AMS_COMPATIBLE), cardA)
    const origWriteA = cardA.writeSingleBlock.bind(cardA)
    const origAuthA = cardA.authenticateSector.bind(cardA)
    let droppedA = false
    cardA.writeSingleBlock = async (i, b) => {
      if (i === 0 && !equalBytes(b.slice(0, 4), cardA.uid)) { droppedA = true; return }
      return origWriteA(i, b)
    }
    cardA.authenticateSector = async (s, k, a) => {
      if (droppedA && s === 0) throw new Error('RF lost after Block 0')
      return origAuthA(s, k, a)
    }
    assert.equal((await tap(r, r.manage(TagAction.Wipe, inspA1, cuidSettings), cardA)).status, WriteStatus.WipeVerificationPending)
    cardA.writeSingleBlock = origWriteA
    cardA.authenticateSector = origAuthA
    assert.equal(hex(cardA.uid), uidA)

    // Wipe B: real UID switch + auth drops after Block 0 -> independent WipeVerificationPending for B!
    const inspB1 = await tap(r, r.inspect(Eco.AMS_COMPATIBLE), cardB)
    const origAuthB = cardB.authenticateSector.bind(cardB)
    let switchedB = false
    const origWriteB = cardB.writeSingleBlock.bind(cardB)
    cardB.writeSingleBlock = async (i, b) => {
      const res = await origWriteB(i, b)
      if (i === 0 && hex(b.slice(0, 4)) !== uidB) switchedB = true
      return res
    }
    cardB.authenticateSector = async (s, k, a) => {
      if (switchedB && s === 0) throw new Error('RF lost after Block 0 B')
      return origAuthB(s, k, a)
    }
    assert.equal((await tap(r, r.manage(TagAction.Wipe, inspB1, cuidSettings), cardB)).status, WriteStatus.WipeVerificationPending)
    cardB.writeSingleBlock = origWriteB
    cardB.authenticateSector = origAuthB
    assert.equal(r.pendingWipeVerifications().length, 2)

    // Re-inspect card A (still uidA) and re-wipe cleanly -> succeeds AND supersedes A's stale pending wipe while keeping B!
    const inspA2 = await tap(r, r.inspect(Eco.AMS_COMPATIBLE), cardA)
    assert.equal(inspA2.canWipeCuid, true)
    assert.equal((await tap(r, r.manage(TagAction.Wipe, inspA2, cuidSettings), cardA)).status, WriteStatus.Success)
    assert.equal(r.pendingWipeVerifications().length, 1)
    assert.equal(r.pendingWipeVerifications()[0].oldUidHex, uidB)

    // Reopen confirms A's stale pending wipe is permanently gone and B's independent pending wipe is intact!
    const reopened = await SpoolSnapTapRuntime.open(ctx)
    assert.equal(reopened.pendingWipeVerifications().length, 1)
    assert.equal(reopened.pendingWipeVerifications()[0].oldUidHex, uidB)
    const rows = await reopened.ledger()
    const rowA = rows.find(x => x.spoolId === writeA.record.spoolId)
    assert.equal(rowA.status, 'EMPTY')
    assert.equal(rowA.pendingUids, '')
  }

  // 2. journal.put('pending-wipes') succeeds + journal.flush() throws -> 0 Block 0 writes, 0 in-memory, 0 on reopen!
  {
    const ctx = {
      resourceManager: {
        async getRawFileContent(name) { return readFileSync(join(assets, name.replace(/^rfid\//, ''))) }
      }
    }
    t.after(() => ctx.db?.close())
    const r = await SpoolSnapTapRuntime.open(ctx)
    await r.saveSettings(cuidSettings)
    const card = new FakeMifareTagIo('CUID')
    const writeOut = await tap(r, r.write(request(Eco.AMS_COMPATIBLE, { variant: marine, settings: cuidSettings })), card)
    const uidBefore = writeOut.uidHex
    const insp = await tap(r, r.inspect(Eco.AMS_COMPATIBLE), card)

    const realPut = r.journal.put.bind(r.journal)
    const realFlush = r.journal.flush.bind(r.journal)
    let pendingPutSeen = false
    r.journal.put = async (k, v) => {
      if (k === 'pending-wipes') pendingPutSeen = true
      return realPut(k, v)
    }
    r.journal.flush = async () => {
      if (pendingPutSeen) {
        pendingPutSeen = false
        throw new Error('Disk flush failed on pending-wipes')
      }
      return realFlush()
    }
    const wipeRes = await tap(r, r.manage(TagAction.Wipe, insp, cuidSettings), card)
    assert.equal(wipeRes.status, WriteStatus.Error)
    assert.equal(hex(card.uid), uidBefore)
    assert.equal(r.pendingWipeVerifications().length, 0)
    assert.equal(ctx.stores.get('spool_pending_writes').has('pending-wipes'), false)
    const reopened = await SpoolSnapTapRuntime.open(ctx)
    assert.equal(reopened.pendingWipeVerifications().length, 0)
  }
})

test('N04 [P2] + Line 126 reactivity: hilog.warn strips spoolId/uidHex AND non-last pending wipe transition increments session.revision', async t => {
  const cuidSettings = { ...defaults(), tagType: 'CUID', cuidAccessMode: 'REUSABLE_8F0787' }
  const green = catalog.variants.find(v => v.nameEn === 'Bambu Green' && v.material === 'PLA Basic')
  const ctx = {
    resourceManager: {
      async getRawFileContent(name) { return readFileSync(join(assets, name.replace(/^rfid\//, ''))) }
    }
  }
  t.after(() => ctx.db?.close())
  const r = await SpoolSnapTapRuntime.open(ctx)
  await r.saveSettings(cuidSettings)

  const cardA = new FakeMifareTagIo('CUID')
  const writeA = await tap(r, r.write(request(Eco.AMS_COMPATIBLE, { variant: marine, settings: cuidSettings })), cardA)
  const cardB = new FakeMifareTagIo('CUID')
  const writeB = await tap(r, r.write(request(Eco.AMS_COMPATIBLE, { variant: green, settings: cuidSettings })), cardB)

  // Put both A and B into WipeVerificationPending (so A is index 0, B is last index 1).
  for (const [card, oldUid] of [[cardA, writeA.uidHex], [cardB, writeB.uidHex]]) {
    const insp = await tap(r, r.inspect(Eco.AMS_COMPATIBLE), card)
    const origW = card.writeSingleBlock.bind(card)
    const origA = card.authenticateSector.bind(card)
    let switched = false
    card.writeSingleBlock = async (i, b) => {
      const res = await origW(i, b)
      if (i === 0 && hex(b.slice(0, 4)) !== oldUid) switched = true
      return res
    }
    card.authenticateSector = async (s, k, a) => {
      if (switched && s === 0) throw new Error('RF drop after UID switch')
      return origA(s, k, a)
    }
    assert.equal((await tap(r, r.manage(TagAction.Wipe, insp, cuidSettings), card)).status, WriteStatus.WipeVerificationPending)
    card.writeSingleBlock = origW
    card.authenticateSector = origA
  }
  const itemsBefore = r.pendingWipeVerifications()
  assert.equal(itemsBefore.length, 2)
  assert.equal(itemsBefore[0].oldUidHex, writeA.uidHex)
  assert.equal(itemsBefore[1].oldUidHex, writeB.uidHex)

  // Capture hilog.warn calls and force reclaimWipedCuidUid to return false while verifying A (non-last item!).
  const warnCalls = []
  t.mock.method(hilog, 'warn', (...args) => warnCalls.push(args))
  const realReclaim = r.repository.reclaimWipedCuidUid.bind(r.repository)
  r.repository.reclaimWipedCuidUid = async () => false

  const revBefore = r.session.revision
  const lastOpBefore = r.session.pendingWipeOperationId
  const lastPhaseBefore = r.session.pendingWipePhase
  const countBefore = r.session.pendingWipeCount

  const resA = await tap(r, r.verifyPendingWipe(itemsBefore[0].operationId), cardA)
  assert.equal(resA.status, WriteStatus.WrittenLedgerFailed)

  // N04: hilog.warn MUST NOT include spoolId or uidHex!
  assert.equal(warnCalls.length, 1)
  const loggedText = warnCalls[0].map(String).join(' ')
  assert.ok(loggedText.includes('wipe_reclaim_skipped_ledger_state'))
  assert.equal(loggedText.includes(writeA.record.spoolId), false)
  assert.equal(loggedText.includes(writeA.uidHex), false)

  // Line 126: Even though last item B did not change, session.revision MUST have incremented!
  assert.equal(r.session.pendingWipeOperationId, lastOpBefore)
  assert.equal(r.session.pendingWipePhase, lastPhaseBefore)
  assert.equal(r.session.pendingWipeCount, countBefore)
  assert.ok(r.session.revision > revBefore, `expected revision ${r.session.revision} > ${revBefore}`)
  assert.equal(r.pendingWipeVerifications()[0].phase, 'CardVerifiedPendingLedger')

  // Restore real reclaim and verify tap-free retry succeeds.
  r.repository.reclaimWipedCuidUid = realReclaim
  const revBeforeRetry = r.session.revision
  assert.equal((await r.retryPendingWipeLedger(itemsBefore[0].operationId)).status, WriteStatus.Success)
  assert.ok(r.session.revision > revBeforeRetry)
  assert.equal(r.pendingWipeVerifications().length, 1)
})

test('R05(d) (#98 P1 #1): Transient or persistent PreUnlockIntent delete failure during clean CUID overwrite or wipe (local & foreign) NEVER deadlocks restart', async t => {
  const cuidSettings = { ...defaults(), tagType: 'CUID', cuidAccessMode: 'REUSABLE_8F0787' }
  const green = catalog.variants.find(v => v.nameEn === 'Bambu Green' && v.material === 'PLA Basic')
  const makeCtx = () => {
    const ctx = {
      resourceManager: {
        async getRawFileContent(name) { return readFileSync(join(assets, name.replace(/^rfid\//, ''))) }
      }
    }
    t.after(() => ctx.db?.close())
    return ctx
  }

  // 1. Clean CUID overwrite with transient (1-shot) AND persistent (all-run) delete failure -> restart is Idle, 0 deadlock!
  for (const persistent of [false, true]) {
    const ctx = makeCtx()
    const r = await SpoolSnapTapRuntime.open(ctx)
    const cuid = new FakeMifareTagIo('CUID')
    const init = await tap(r, r.write(request(Eco.AMS_COMPATIBLE, { variant: marine, settings: cuidSettings })), cuid)
    const prompt = await tap(r, r.write(request(Eco.AMS_COMPATIBLE, { variant: green, settings: cuidSettings })), cuid)
    const realDel = r.journal.delete.bind(r.journal)
    let delFails = 0
    r.journal.delete = async k => {
      if (k === 'sector0-recovery-' + init.uidHex && (persistent || delFails === 0)) {
        delFails++
        throw new Error('Transient delete failure')
      }
      return realDel(k)
    }
    const over = await tap(r, r.write(request(Eco.AMS_COMPATIBLE, {
      variant: green, settings: cuidSettings, confirmedUid: prompt.uidHex
    })), cuid)
    assert.equal(over.status, WriteStatus.Success, 'overwrite persistent=' + persistent)
    assert.notEqual(over.uidHex, init.uidHex)
    assert.ok(delFails >= 1)
    if (!persistent) {
      assert.equal(ctx.stores.get('spool_pending_writes').has('sector0-recovery-' + init.uidHex), false)
    }

    const reopened = await SpoolSnapTapRuntime.open(ctx)
    assert.equal(reopened.session.phase, 'Idle', 'overwrite reopen persistent=' + persistent)
    assert.equal(reopened.session.rollbackRecoveryUid, '', 'overwrite reopen persistent=' + persistent)
    assert.equal(ctx.stores.get('spool_pending_writes').has('sector0-recovery-' + init.uidHex), false)
    const nextCard = new FakeNtagTagIo(504)
    assert.equal((await tap(reopened, reopened.write(request(Eco.OPEN_SPOOL)), nextCard)).status, WriteStatus.Success)
  }

  // 2. Clean CUID wipe (local transient, local persistent, AND foreign transient) -> restart is Idle, 0 deadlock!
  for (const mode of ['local-transient', 'local-persistent', 'foreign-transient']) {
    const ctx = makeCtx()
    const r = await SpoolSnapTapRuntime.open(ctx)
    await r.saveSettings(cuidSettings)
    const cuid = new FakeMifareTagIo('CUID')
    let oldUid
    if (mode === 'foreign-transient') {
      const otherCtx = makeCtx()
      const rOther = await SpoolSnapTapRuntime.open(otherCtx)
      const initOther = await tap(rOther, rOther.write(request(Eco.AMS_COMPATIBLE, { variant: marine, settings: cuidSettings })), cuid)
      oldUid = initOther.uidHex
    } else {
      const initLocal = await tap(r, r.write(request(Eco.AMS_COMPATIBLE, { variant: marine, settings: cuidSettings })), cuid)
      oldUid = initLocal.uidHex
    }
    const insp = await tap(r, r.inspect(Eco.AMS_COMPATIBLE), cuid)
    assert.equal(insp.canWipeCuid, true, mode)
    const realDel = r.journal.delete.bind(r.journal)
    let delFails = 0
    r.journal.delete = async k => {
      if (k === 'sector0-recovery-' + oldUid && (mode === 'local-persistent' || delFails === 0)) {
        delFails++
        throw new Error('Delete failure during wipe')
      }
      return realDel(k)
    }
    const wiped = await tap(r, r.manage(TagAction.Wipe, insp, cuidSettings), cuid)
    assert.equal(wiped.status, WriteStatus.Success, mode)
    assert.ok(delFails >= 1, mode)

    const reopened = await SpoolSnapTapRuntime.open(ctx)
    assert.equal(reopened.session.phase, 'Idle', mode)
    assert.equal(reopened.session.rollbackRecoveryUid, '', mode)
    assert.equal(ctx.stores.get('spool_pending_writes').has('sector0-recovery-' + oldUid), false, mode)
    const nextCard = new FakeNtagTagIo(504)
    assert.equal((await tap(reopened, reopened.write(request(Eco.OPEN_SPOOL)), nextCard)).status, WriteStatus.Success, mode)
  }
})

test('R09 (#98 P2 #2): Mutating record.tagType or record.remainingWeightG on pending FUID verified receipt isolates cleanly in both same-process and cold-start', async t => {
  const makeCtx = () => {
    const ctx = {
      resourceManager: {
        async getRawFileContent(name) { return readFileSync(join(assets, name.replace(/^rfid\//, ''))) }
      }
    }
    t.after(() => ctx.db?.close())
    return ctx
  }

  for (const [label, mutate] of [
    ['tagType=CUID', rec => { rec.record.tagType = 'CUID' }],
    ['remainingWeightG=123', rec => { rec.record.remainingWeightG = 123 }]
  ]) {
    for (const coldStart of [false, true]) {
      const ctx = makeCtx()
      const r = await SpoolSnapTapRuntime.open(ctx)
      const origMark = r.repository.markTagWritten.bind(r.repository)
      r.repository.markTagWritten = async () => false
      const card = new FakeMifareTagIo('FUID')
      const out = await tap(r, r.write(request(Eco.AMS_COMPATIBLE)), card)
      assert.equal(out.status, WriteStatus.WrittenLedgerFailed)
      r.repository.markTagWritten = origMark

      const store = ctx.stores.get('spool_pending_writes')
      const parsed = JSON.parse(store.get('verified'))
      mutate(parsed)
      const mutatedRaw = JSON.stringify(parsed)
      store.set('verified', mutatedRaw)

      const targetRuntime = coldStart ? await SpoolSnapTapRuntime.open(ctx) : r
      if (!coldStart) await targetRuntime.ledger()

      const tagDesc = `${label} (${coldStart ? 'cold' : 'same-proc'})`
      assert.equal(targetRuntime.session.phase, 'SafetyStopped', tagDesc)
      assert.equal(store.get('verified'), mutatedRaw, tagDesc)
      assert.equal(await targetRuntime.retryRecovery(), false, tagDesc)
      const allocRow = ctx.db.prepare('SELECT state, writtenAt FROM tag_allocations WHERE spoolId = ?').get(parsed.record.spoolId)
      assert.equal(allocRow.state, 'IN_FLIGHT', tagDesc)
      assert.equal(allocRow.writtenAt, null, tagDesc)
    }
  }
})

// ==================== Round-5 Final Surgical Hardening Regression Tests (R05, N05, R09, N03) ====================

test('R05 [P1] Round-5: All 8 delete-fail combinations (local & foreign, wipe & overwrite, transient & persistent) + dual delete/put fail retire cleanly while preserving genuine RollbackFailed', async t => {
  const cuidSettings = { ...defaults(), tagType: 'CUID', cuidAccessMode: 'REUSABLE_8F0787' }
  const green = catalog.variants.find(v => v.nameEn === 'Bambu Green' && v.material === 'PLA Basic')
  const makeCtx = () => {
    const ctx = {
      resourceManager: {
        async getRawFileContent(name) { return readFileSync(join(assets, name.replace(/^rfid\//, ''))) }
      }
    }
    t.after(() => ctx.db?.close())
    return ctx
  }

  // 1. All 8 combinations (wipe/over x local/foreign x transient/persistent delete fail)
  for (const mode of ['wipe', 'over']) {
    for (const foreign of [false, true]) {
      for (const persistent of [false, true]) {
        const label = `${mode}/${foreign ? 'foreign' : 'local'}/${persistent ? 'persistent' : 'transient'}`
        const ctx = makeCtx()
        const r = await SpoolSnapTapRuntime.open(ctx)
        await r.saveSettings(cuidSettings)
        const otherCtx = foreign ? makeCtx() : null
        const otherR = otherCtx ? await SpoolSnapTapRuntime.open(otherCtx) : null
        const f = new FakeMifareTagIo('CUID')
        const init = await tap(otherR ?? r, (otherR ?? r).write(request(Eco.AMS_COMPATIBLE, { variant: marine, settings: cuidSettings })), f)
        assert.equal(init.status, WriteStatus.Success, label)
        const uid = init.uidHex
        const key = 'sector0-recovery-' + uid
        const realDel = r.journal.delete.bind(r.journal)
        let delFails = 0
        r.journal.delete = async k => {
          if (k === key && (persistent || delFails === 0)) {
            delFails++
            throw new Error('Delete unavailable')
          }
          return realDel(k)
        }
        let res
        if (mode === 'wipe') {
          const insp = await tap(r, r.inspect(Eco.AMS_COMPATIBLE), f)
          assert.equal(insp?.canWipeCuid, true, label)
          res = await tap(r, r.manage(TagAction.Wipe, insp, cuidSettings), f)
        } else {
          const prompt = await tap(r, r.write(request(Eco.AMS_COMPATIBLE, { variant: green, settings: cuidSettings })), f)
          assert.equal(prompt.status, WriteStatus.RequiresOverwriteConfirmation, label)
          res = await tap(r, r.write(request(Eco.AMS_COMPATIBLE, { variant: green, settings: cuidSettings, confirmedUid: uid })), f)
        }
        assert.equal(res.status, WriteStatus.Success, label)
        assert.ok(delFails > 0, label)

        const q = await SpoolSnapTapRuntime.open(ctx)
        assert.equal(q.session.phase, 'Idle', label)
        assert.equal(await q.retryRecovery(), true, label)
        assert.equal(q.session.phase, 'Idle', label)
        assert.equal(q.session.rollbackRecoveryUid, '', label)
        assert.equal(ctx.stores.get('spool_pending_writes').has(key), false, label)
        const ntag = new FakeNtagTagIo(504)
        assert.equal((await tap(q, q.write(request(Eco.OPEN_SPOOL)), ntag)).status, WriteStatus.Success, label)
      }
    }
  }

  // 2. Foreign card overwrite when BOTH delete AND Retired-tombstone put fail -> SQLite retired_sector0 converges on restart!
  {
    const ctx = makeCtx()
    const r = await SpoolSnapTapRuntime.open(ctx)
    const otherCtx = makeCtx()
    const otherR = await SpoolSnapTapRuntime.open(otherCtx)
    const f = new FakeMifareTagIo('CUID')
    const init = await tap(otherR, otherR.write(request(Eco.AMS_COMPATIBLE, { variant: marine, settings: cuidSettings })), f)
    const uid = init.uidHex
    const key = 'sector0-recovery-' + uid
    const prompt = await tap(r, r.write(request(Eco.AMS_COMPATIBLE, { variant: green, settings: cuidSettings })), f)
    const realDel = r.journal.delete.bind(r.journal)
    const realPut = r.journal.put.bind(r.journal)
    let seenPreUnlock = false
    r.journal.put = async (k, v) => {
      if (k === key) {
        if (seenPreUnlock) throw new Error('Retired tombstone put blocked')
        seenPreUnlock = true
      }
      return realPut(k, v)
    }
    r.journal.delete = async k => {
      if (k === key) throw new Error('Delete blocked')
      return realDel(k)
    }
    const over = await tap(r, r.write(request(Eco.AMS_COMPATIBLE, { variant: green, settings: cuidSettings, confirmedUid: uid })), f)
    assert.equal(over.status, WriteStatus.Success)
    const q = await SpoolSnapTapRuntime.open(ctx)
    assert.equal(q.session.phase, 'Idle')
    assert.equal(q.session.rollbackRecoveryUid, '')
    assert.equal(ctx.stores.get('spool_pending_writes').has(key), false)
  }

  // 3. Conflict control: genuine state==='RollbackFailed' MUST NEVER be pruned even if a later RECLAIMED row exists!
  {
    const ctx = makeCtx()
    const r = await SpoolSnapTapRuntime.open(ctx)
    const fuid = new FakeMifareTagIo('FUID')
    const init = await tap(r, r.write(request(Eco.AMS_COMPATIBLE, { variant: marine })), fuid)
    const prompt = await tap(r, r.write(request(Eco.AMS_COMPATIBLE, { variant: green, settings: cuidSettings })), fuid)
    fuid.failRestore = true
    const failed = await tap(r, r.write(request(Eco.AMS_COMPATIBLE, {
      variant: green, settings: cuidSettings, confirmedUid: prompt.uidHex
    })), fuid)
    assert.equal(failed.status, WriteStatus.ReadOnlyBlock0RollbackFailed)
    assert.equal(r.session.phase, 'AwaitingRollbackRecovery')
    // Inject a later RECLAIMED timestamp for init.uidHex in SQLite.
    ctx.db.prepare("UPDATE tag_allocations SET state = 'RECLAIMED', reclaimedAt = ? WHERE uidHex = ?")
      .run(Date.now() + 5000, init.uidHex)

    const reopened = await SpoolSnapTapRuntime.open(ctx)
    assert.equal(reopened.session.phase, 'AwaitingRollbackRecovery')
    assert.equal(reopened.session.rollbackRecoveryUid, init.uidHex)
    assert.equal((await reopened.write(request(Eco.OPEN_SPOOL))).detail, 'Busy')
    fuid.failRestore = false
    assert.equal((await tap(reopened, reopened.recoverSector0Rollback(), fuid)).status, WriteStatus.Success)
    assert.equal(AccessBits.mode(fuid.blocks[3]), AccessBitMode.BAMBU_ORIGINAL_878787)
    assert.equal(reopened.session.phase, 'Idle')
  }
})

test('N05 [P1] Round-5: Normal RF drop during CuidWipeEngine right after Block 3 #2 factory keys recovers cleanly and allows re-wipe while rejecting unrelated blank cards', async t => {
  const cu = { ...defaults(), tagType: 'CUID', cuidAccessMode: 'REUSABLE_8F0787' }
  const orig = { ...defaults(), tagType: 'CUID', cuidAccessMode: 'ORIGINAL_878787' }
  const makeCtx = () => {
    const ctx = {
      resourceManager: {
        async getRawFileContent(name) { return readFileSync(join(assets, name.replace(/^rfid\//, ''))) }
      }
    }
    t.after(() => ctx.db?.close())
    return ctx
  }

  for (const initMode of [orig, cu]) {
    for (const n of [1, 2]) {
      for (const ackDrop of (n === 2 ? [false, true] : [false])) {
        const label = `${initMode.cuidAccessMode}/n=${n}/ackDrop=${ackDrop}`
        const ctx = makeCtx()
        const r = await SpoolSnapTapRuntime.open(ctx)
        await r.saveSettings(cu)
        const f = new FakeMifareTagIo('CUID')
        const init = await tap(r, r.write(request(Eco.AMS_COMPATIBLE, { variant: marine, settings: initMode })), f)
        const uid = init.uidHex
        const insp1 = await tap(r, r.inspect(Eco.AMS_COMPATIBLE), f)
        assert.equal(insp1?.canWipeCuid, true, label)

        let b3Count = 0
        let lost = false
        const origW = f.writeSingleBlock.bind(f)
        const origA = f.authenticateSector.bind(f)
        f.writeSingleBlock = async (b, data) => {
          await origW(b, data)
          if (b === 3 && ++b3Count === n) {
            lost = true
            if (ackDrop) throw new Error('ACK lost on Block 3 #2')
          }
        }
        f.authenticateSector = async (...args) => {
          if (lost) throw new Error('Card removed')
          return origA(...args)
        }
        await tap(r, r.manage(TagAction.Wipe, insp1, cu), f)
        assert.equal(hex(f.blocks[3].slice(0, 6)) === 'FFFFFFFFFFFF', n === 2, label)
        f.writeSingleBlock = origW
        f.authenticateSector = origA

        const q = await SpoolSnapTapRuntime.open(ctx)
        assert.equal(q.session.phase, 'AwaitingRollbackRecovery', label)
        assert.equal(q.session.rollbackRecoveryUid, uid, label)
        assert.equal(await q.retryRecovery(), true, label)

        // Unrelated all-factory blank card with spoofed same UID MUST BE REJECTED (0 RF writes)!
        const spoofBlank = new FakeMifareTagIo('CUID')
        spoofBlank.blocks[0].set(f.blocks[0], 0)
        const spoofWritesBefore = spoofBlank.writes.length
        const spoofRes = await tap(q, q.recoverSector0Rollback(), spoofBlank)
        assert.equal(spoofRes.status, WriteStatus.Error, label)
        assert.equal(spoofBlank.writes.length, spoofWritesBefore, label)
        assert.equal(q.session.phase, 'AwaitingRollbackRecovery', label)

        // Genuine original card restores Sector 0 cleanly (back to original ACL & derived keys)!
        const rec = await tap(q, q.recoverSector0Rollback(), f)
        assert.equal(rec.status, WriteStatus.Success, label)
        assert.equal(q.session.phase, 'Idle', label)
        assert.equal(AccessBits.mode(f.blocks[3]),
          initMode.cuidAccessMode === 'ORIGINAL_878787' ? AccessBitMode.BAMBU_ORIGINAL_878787 : AccessBitMode.CUID_REUSABLE_8F0787,
          label)

        // Re-inspecting shows canWipeCuid === true and subsequent wipe completes cleanly to Success!
        const insp2 = await tap(q, q.inspect(Eco.AMS_COMPATIBLE), f)
        assert.equal(insp2?.canWipeCuid, true, label)
        assert.equal(insp2?.canRestoreCuid, false, label)
        const wiped = await tap(q, q.manage(TagAction.Wipe, insp2, cu), f)
        assert.equal(wiped.status, WriteStatus.Success, label)
        assert.equal(q.session.phase, 'Idle', label)
        assert.deepEqual([...ctx.stores.get('spool_pending_writes').keys()], [], label)
      }
    }
  }
})

test('R09 [P1] Round-5: Full-table write_sessions integrity gate blocks multi-spool verified replay (0 SQLite changes) and single-spool no-receipt abandonSession/write bypass', async t => {
  const cu = { ...defaults(), tagType: 'CUID', cuidAccessMode: 'REUSABLE_8F0787' }
  const fu = { ...defaults(), tagType: 'FUID' }
  const green = catalog.variants.find(v => v.nameEn === 'Bambu Green' && v.material === 'PLA Basic')
  const makeCtx = () => {
    const ctx = {
      resourceManager: {
        async getRawFileContent(name) { return readFileSync(join(assets, name.replace(/^rfid\//, ''))) }
      }
    }
    t.after(() => ctx.db?.close())
    return ctx
  }

  // 1. Multi-spool: corrupt acknowledged session A + valid pending verified B across ledger(), commitVerified(), and cold open().
  for (const entryPoint of ['ledger', 'commitVerified', 'cold']) {
    const ctx = makeCtx()
    const r = await SpoolSnapTapRuntime.open(ctx)
    const cardA = new FakeMifareTagIo('CUID')
    cardA.failAt = 4
    assert.equal((await tap(r, r.write(request(Eco.AMS_COMPATIBLE, { variant: marine, settings: cu })), cardA)).status, 'TearInterrupted')
    assert.equal(await r.abandonSession(r.session.sessionId), true)
    const rowA = ctx.db.prepare('SELECT spoolId, payload FROM write_sessions').get()
    const sessA = JSON.parse(rowA.payload)
    assert.equal(sessA.acknowledged, true)

    const origMark = r.repository.markTagWritten.bind(r.repository)
    r.repository.markTagWritten = async () => false
    assert.equal((await tap(r, r.write(request(Eco.AMS_COMPATIBLE, { variant: green, settings: fu })), new FakeMifareTagIo('FUID'))).status,
      WriteStatus.WrittenLedgerFailed)
    r.repository.markTagWritten = origMark

    sessA.params.tagType = 'FUID' // mismatches CUID parent spool A!
    const badPayloadA = JSON.stringify(sessA)
    ctx.db.prepare('UPDATE write_sessions SET payload = ? WHERE spoolId = ?').run(badPayloadA, rowA.spoolId)

    const beforeChanges = ctx.db.prepare('SELECT total_changes() AS c').get().c
    const beforeStates = ctx.db.prepare('SELECT state FROM tag_allocations ORDER BY rowid').all().map(x => x.state)
    let target = r
    if (entryPoint === 'cold') {
      target = await SpoolSnapTapRuntime.open(ctx)
    } else if (entryPoint === 'ledger') {
      await target.ledger()
    } else {
      await assert.rejects(() => target.commitVerified())
    }
    assert.equal(ctx.db.prepare('SELECT total_changes() AS c').get().c - beforeChanges, 0, entryPoint)
    assert.deepEqual(ctx.db.prepare('SELECT state FROM tag_allocations ORDER BY rowid').all().map(x => x.state), beforeStates, entryPoint)
    assert.equal(target.session.phase, 'SafetyStopped', entryPoint)
    assert.equal(ctx.stores.get('spool_pending_writes').has('verified'), true, entryPoint)
    assert.equal(ctx.db.prepare('SELECT payload FROM write_sessions WHERE spoolId = ?').get(rowA.spoolId).payload, badPayloadA, entryPoint)
    assert.equal(await target.retryRecovery(), false, entryPoint)
    assert.equal(target.session.phase, 'SafetyStopped', entryPoint)
  }

  // 2. Single-spool no-receipt same-process bypass via abandonSession() (badJson & ack+tagType) -> blocked with 0 SQLite & 0 RF writes!
  for (const kind of ['badJson', 'ackTagType']) {
    const ctx = makeCtx()
    const r = await SpoolSnapTapRuntime.open(ctx)
    const cardA = new FakeMifareTagIo('CUID')
    cardA.failAt = 4
    assert.equal((await tap(r, r.write(request(Eco.AMS_COMPATIBLE, { variant: marine, settings: cu })), cardA)).status, 'TearInterrupted')
    const row = ctx.db.prepare('SELECT spoolId, payload FROM write_sessions').get()
    const bad = kind === 'badJson'
      ? '{broken-json'
      : JSON.stringify({ ...JSON.parse(row.payload), acknowledged: true, params: { ...JSON.parse(row.payload).params, tagType: 'FUID' } })
    ctx.db.prepare('UPDATE write_sessions SET payload = ? WHERE spoolId = ?').run(bad, row.spoolId)

    const beforeChanges = ctx.db.prepare('SELECT total_changes() AS c').get().c
    assert.equal(await r.abandonSession(r.session.sessionId), false, kind)
    assert.equal(r.session.phase, 'SafetyStopped', kind)
    assert.equal(ctx.db.prepare('SELECT total_changes() AS c').get().c - beforeChanges, 0, kind)

    const cardB = new FakeMifareTagIo('FUID')
    const wB = await r.write(request(Eco.AMS_COMPATIBLE, { variant: green, settings: fu }))
    assert.equal(wB.detail, 'Busy', kind)
    assert.equal(cardB.writes.length, 0, kind)
    assert.equal(ctx.db.prepare('SELECT total_changes() AS c').get().c - beforeChanges, 0, kind)
    assert.equal(ctx.db.prepare('SELECT payload FROM write_sessions WHERE spoolId = ?').get(row.spoolId).payload, bad, kind)
  }
})

test('N03 [P2] Round-5: Durable SQLite settled_wipes converges post-settlement cleanup flush() failures on restart (pair [old A, B, new A] -> [B], single [old A, new A] -> [], and foreign)', async t => {
  const cu = { ...defaults(), tagType: 'CUID', cuidAccessMode: 'REUSABLE_8F0787' }
  const green = catalog.variants.find(v => v.nameEn === 'Bambu Green' && v.material === 'PLA Basic')
  const makeCtx = () => {
    const ctx = {
      resourceManager: {
        async getRawFileContent(name) { return readFileSync(join(assets, name.replace(/^rfid\//, ''))) }
      }
    }
    t.after(() => ctx.db?.close())
    return ctx
  }
  const dropWipe = async (r, f, ackNoPersist) => {
    const oldUid = hex(f.uid)
    const insp = await tap(r, r.inspect(Eco.AMS_COMPATIBLE), f)
    assert.equal(insp?.canWipeCuid, true)
    const origW = f.writeSingleBlock.bind(f)
    const origA = f.authenticateSector.bind(f)
    let switched = false
    f.writeSingleBlock = async (i, b) => {
      if (i === 0 && hex(b.slice(0, 4)) !== oldUid) {
        switched = true
        if (ackNoPersist) return
      }
      return origW(i, b)
    }
    f.authenticateSector = async (...args) => {
      if (switched && args[0] === 0) throw new Error('Lost field')
      return origA(...args)
    }
    try {
      const res = await tap(r, r.manage(TagAction.Wipe, insp, cu), f)
      assert.equal(res.status, WriteStatus.WipeVerificationPending)
    } finally {
      f.writeSingleBlock = origW
      f.authenticateSector = origA
    }
  }

  // 1. Pair [old A, B, new A] -> final put('[B]') ok + flush() throws -> restart converges to [B] cleanly!
  {
    const ctx = makeCtx()
    const r0 = await SpoolSnapTapRuntime.open(ctx)
    await r0.saveSettings(cu)
    const a = new FakeMifareTagIo('CUID')
    const b = new FakeMifareTagIo('CUID')
    await tap(r0, r0.write(request(Eco.AMS_COMPATIBLE, { variant: marine, settings: cu })), a)
    await dropWipe(r0, a, true)
    await tap(r0, r0.write(request(Eco.AMS_COMPATIBLE, { variant: green, settings: cu })), b)
    await dropWipe(r0, b, false)

    const r1 = await SpoolSnapTapRuntime.open(ctx)
    const listBefore = r1.pendingWipeVerifications()
    assert.equal(listBefore.length, 2)
    const realPut = r1.journal.put.bind(r1.journal)
    const realFlush = r1.journal.flush.bind(r1.journal)
    let failNextFlush = false
    r1.journal.put = async (k, v) => {
      await realPut(k, v)
      if (k === 'pending-wipes' && JSON.parse(v).length === 1) failNextFlush = true
    }
    r1.journal.flush = async () => {
      if (failNextFlush) {
        failNextFlush = false
        throw new Error('Post-settlement flush failure')
      }
      return realFlush()
    }
    const inspA = await tap(r1, r1.inspect(Eco.AMS_COMPATIBLE), a)
    assert.equal((await tap(r1, r1.manage(TagAction.Wipe, inspA, cu), a)).status, WriteStatus.Success)
    assert.deepEqual(r1.pendingWipeVerifications(), [listBefore[1]])

    // Restart MUST converge to [B] without resurrecting either A reminder!
    const r2 = await SpoolSnapTapRuntime.open(ctx)
    assert.deepEqual(r2.pendingWipeVerifications(), [listBefore[1]])
    assert.equal((await tap(r2, r2.verifyPendingWipe(listBefore[1].operationId), b)).status, WriteStatus.Success)
    assert.deepEqual((await SpoolSnapTapRuntime.open(ctx)).pendingWipeVerifications(), [])
  }

  // 2. Single-card [old A, new A] -> final delete('pending-wipes') ok + flush() throws -> restart converges to []!
  {
    const ctx = makeCtx()
    const r0 = await SpoolSnapTapRuntime.open(ctx)
    await r0.saveSettings(cu)
    const a = new FakeMifareTagIo('CUID')
    await tap(r0, r0.write(request(Eco.AMS_COMPATIBLE, { variant: marine, settings: cu })), a)
    await dropWipe(r0, a, true)

    const r1 = await SpoolSnapTapRuntime.open(ctx)
    const realDel = r1.journal.delete.bind(r1.journal)
    const realFlush = r1.journal.flush.bind(r1.journal)
    let failDelFlush = false
    r1.journal.delete = async k => {
      await realDel(k)
      if (k === 'pending-wipes') failDelFlush = true
    }
    r1.journal.flush = async () => {
      if (failDelFlush) {
        failDelFlush = false
        throw new Error('Single-card delete flush failure')
      }
      return realFlush()
    }
    const inspA = await tap(r1, r1.inspect(Eco.AMS_COMPATIBLE), a)
    assert.equal((await tap(r1, r1.manage(TagAction.Wipe, inspA, cu), a)).status, WriteStatus.Success)
    assert.deepEqual(r1.pendingWipeVerifications(), [])

    const r2 = await SpoolSnapTapRuntime.open(ctx)
    assert.deepEqual(r2.pendingWipeVerifications(), [])
    assert.equal((await r2.ledger())[0].pendingUids, '')
  }
})

test('Gap 1 (#113): verifyPendingWipe, retryPendingWipeLedger, and dismissLegacyPendingWipe enforce full-table integrity gate with 0 SQLite and 0 RF writes', async t => {
  const cu = { ...defaults(), tagType: 'CUID', cuidAccessMode: 'REUSABLE_8F0787' }
  const green = catalog.variants.find(v => v.nameEn === 'Bambu Green' && v.material === 'PLA Basic')
  const makeCtx = () => {
    const ctx = {
      resourceManager: {
        async getRawFileContent(name) { return readFileSync(join(assets, name.replace(/^rfid\//, ''))) }
      }
    }
    t.after(() => ctx.db?.close())
    return ctx
  }
  const setupOtherCorruptAndPending = async (mode, corruptKind) => {
    const ctx = makeCtx()
    const r = await SpoolSnapTapRuntime.open(ctx)
    await r.saveSettings(cu)
    // Spool A: acknowledged tear session that we will corrupt later.
    const cardA = new FakeMifareTagIo('CUID')
    cardA.failAt = 4
    assert.equal((await tap(r, r.write(request(Eco.AMS_COMPATIBLE, { variant: marine, settings: cu })), cardA)).status, 'TearInterrupted')
    assert.equal(await r.abandonSession(r.session.sessionId), true)
    const rowA = ctx.db.prepare('SELECT spoolId, payload FROM write_sessions').get()

    // Spool B: CUID tag with pending wipe in requested phase.
    const cardB = new FakeMifareTagIo('CUID')
    const initB = await tap(r, r.write(request(Eco.AMS_COMPATIBLE, { variant: green, settings: cu })), cardB)
    assert.equal(initB.status, WriteStatus.Success)
    const spoolB = ctx.db.prepare('SELECT spoolId, createdAt FROM spool_records WHERE spoolId != ?').get(rowA.spoolId)
    let opId = ''
    if (mode === 'AwaitingCardVerify' || mode === 'CardVerifiedPendingLedger') {
      const inspB = await tap(r, r.inspect(Eco.AMS_COMPATIBLE), cardB)
      assert.equal(inspB?.canWipeCuid, true)
      const origW = cardB.writeSingleBlock.bind(cardB)
      const origA = cardB.authenticateSector.bind(cardB)
      let switched = false
      cardB.writeSingleBlock = async (i, b) => {
        if (i === 0 && hex(b.slice(0, 4)) !== initB.uidHex) switched = true
        return origW(i, b)
      }
      cardB.authenticateSector = async (...args) => {
        if (switched && args[0] === 0) throw new Error('Lost field after block 0')
        return origA(...args)
      }
      const wRes = await tap(r, r.manage(TagAction.Wipe, inspB, cu), cardB)
      cardB.writeSingleBlock = origW
      cardB.authenticateSector = origA
      assert.equal(wRes.status, WriteStatus.WipeVerificationPending)
      opId = r.pendingWipeVerifications()[0].operationId
      if (mode === 'CardVerifiedPendingLedger') {
        const origReclaim = r.repository.reclaimWipedCuidUid.bind(r.repository)
        r.repository.reclaimWipedCuidUid = async () => false
        const vRes = await tap(r, r.verifyPendingWipe(opId), cardB)
        r.repository.reclaimWipedCuidUid = origReclaim
        assert.equal(vRes.status, WriteStatus.WrittenLedgerFailed)
        assert.equal(r.pendingWipeVerifications()[0].phase, 'CardVerifiedPendingLedger')
      }
    } else {
      // Inject a legacy RequiresManualReview entry directly in journal and reopen cleanly.
      opId = 'legacy-wipe-' + initB.uidHex
      const legacyEntry = [{
        operationId: opId,
        spoolId: spoolB.spoolId,
        side: 1,
        allocationCreatedAt: spoolB.createdAt,
        media: 'CUID',
        oldUidHex: initB.uidHex,
        expectedUidHex: 'A1B2C3D4',
        expectedBlock0Hex: 'A1B2C3D4040804000000000000000000',
        hasLocalRecord: true,
        phase: 'RequiresManualReview',
        createdAt: Date.now()
      }]
      await r.journal.put('pending-wipes', JSON.stringify(legacyEntry))
      await r.journal.flush()
    }
    const rLive = await SpoolSnapTapRuntime.open(ctx)
    assert.equal(rLive.pendingWipeVerifications().length, 1, `${mode}/${corruptKind}`)

    // Corrupt spool A's write_sessions row AFTER boot (live DB corruption).
    const parsedA = JSON.parse(rowA.payload)
    const badPayloadA = corruptKind === 'badJson'
      ? '{broken-json'
      : JSON.stringify({ ...parsedA, acknowledged: true, params: { ...parsedA.params, tagType: 'FUID' } })
    ctx.db.prepare('UPDATE write_sessions SET payload = ? WHERE spoolId = ?').run(badPayloadA, rowA.spoolId)
    return { ctx, r: rLive, cardB, opId, rowA, badPayloadA }
  }

  for (const corruptKind of ['badJson', 'ackTagType']) {
    // 1. verifyPendingWipe on AwaitingCardVerify -> 0 RF, 0 SQLite changes, SafetyStopped.
    {
      const { ctx, r, cardB, opId, rowA, badPayloadA } = await setupOtherCorruptAndPending('AwaitingCardVerify', corruptKind)
      let rfCalls = 0
      const origA = cardB.authenticateSector.bind(cardB)
      const origR = cardB.readSingleBlock.bind(cardB)
      const origW = cardB.writeSingleBlock.bind(cardB)
      cardB.authenticateSector = async (...args) => { rfCalls++; return origA(...args) }
      cardB.readSingleBlock = async (...args) => { rfCalls++; return origR(...args) }
      cardB.writeSingleBlock = async (...args) => { rfCalls++; return origW(...args) }
      const beforeChanges = ctx.db.prepare('SELECT total_changes() AS c').get().c
      const res = await tap(r, r.verifyPendingWipe(opId), cardB)
      assert.equal(res.detail, 'Busy', `verify(AwaitingCardVerify)/${corruptKind}`)
      assert.equal(r.session.phase, 'SafetyStopped', `verify(AwaitingCardVerify)/${corruptKind}`)
      assert.equal(rfCalls, 0, `verify(AwaitingCardVerify)/${corruptKind}`)
      assert.equal(ctx.db.prepare('SELECT total_changes() AS c').get().c - beforeChanges, 0)
      assert.equal(r.pendingWipeVerifications().length, 1)
      assert.equal(ctx.db.prepare('SELECT payload FROM write_sessions WHERE spoolId = ?').get(rowA.spoolId).payload, badPayloadA)
      assert.equal(await r.retryRecovery(), false)
      assert.equal(r.session.phase, 'SafetyStopped')
    }

    // 2. verifyPendingWipe + retryPendingWipeLedger on CardVerifiedPendingLedger -> 0 SQLite changes, SafetyStopped.
    for (const method of ['verifyPendingWipe', 'retryPendingWipeLedger']) {
      const { ctx, r, opId, rowA, badPayloadA } = await setupOtherCorruptAndPending('CardVerifiedPendingLedger', corruptKind)
      const beforeChanges = ctx.db.prepare('SELECT total_changes() AS c').get().c
      const res = method === 'verifyPendingWipe'
        ? await r.verifyPendingWipe(opId)
        : await r.retryPendingWipeLedger(opId)
      assert.equal(res.detail, 'Busy', `${method}/${corruptKind}`)
      assert.equal(r.session.phase, 'SafetyStopped', `${method}/${corruptKind}`)
      assert.equal(ctx.db.prepare('SELECT total_changes() AS c').get().c - beforeChanges, 0)
      assert.equal(r.pendingWipeVerifications().length, 1)
      assert.equal(ctx.db.prepare('SELECT payload FROM write_sessions WHERE spoolId = ?').get(rowA.spoolId).payload, badPayloadA)
      assert.equal(await r.retryRecovery(), false)
      assert.equal(r.session.phase, 'SafetyStopped')
    }

    // 3. verifyPendingWipe + dismissLegacyPendingWipe on RequiresManualReview -> 0 SQLite changes, SafetyStopped, legacy preserved.
    for (const method of ['verifyPendingWipe', 'dismissLegacyPendingWipe']) {
      const { ctx, r, opId, rowA, badPayloadA } = await setupOtherCorruptAndPending('RequiresManualReview', corruptKind)
      const beforeChanges = ctx.db.prepare('SELECT total_changes() AS c').get().c
      if (method === 'verifyPendingWipe') {
        const res = await r.verifyPendingWipe(opId)
        assert.equal(res.detail, 'Busy', `${method}/${corruptKind}`)
      } else {
        assert.equal(await r.dismissLegacyPendingWipe(opId), false, `${method}/${corruptKind}`)
      }
      assert.equal(r.session.phase, 'SafetyStopped', `${method}/${corruptKind}`)
      assert.equal(ctx.db.prepare('SELECT total_changes() AS c').get().c - beforeChanges, 0)
      assert.equal(r.pendingWipeVerifications().length, 1)
      assert.equal(ctx.db.prepare('SELECT payload FROM write_sessions WHERE spoolId = ?').get(rowA.spoolId).payload, badPayloadA)
      assert.equal(await r.retryRecovery(), false)
      assert.equal(r.session.phase, 'SafetyStopped')
    }
  }
})

test('Gap 2 (#113): READ_LEDGER LEFT JOIN + isSessionConsistentWithRow reject missingAllocation, side2/dualTag mismatches, and non-AMS weightG mismatches', async t => {
  const cu = { ...defaults(), tagType: 'CUID', cuidAccessMode: 'REUSABLE_8F0787' }
  const makeCtx = () => {
    const ctx = {
      resourceManager: {
        async getRawFileContent(name) { return readFileSync(join(assets, name.replace(/^rfid\//, ''))) }
      }
    }
    t.after(() => ctx.db?.close())
    return ctx
  }

  for (const ack of [false, true]) {
    // (a) missingAllocation: spool_records + write_sessions present, tag_allocations deleted -> SafetyStopped, 0 SQLite changes!
    {
      const ctx = makeCtx()
      const r = await SpoolSnapTapRuntime.open(ctx)
      const card = new FakeMifareTagIo('CUID')
      card.failAt = 4
      assert.equal((await tap(r, r.write(request(Eco.AMS_COMPATIBLE, { variant: marine, settings: cu })), card)).status, 'TearInterrupted')
      if (ack) assert.equal(await r.abandonSession(r.session.sessionId), true)
      const row = ctx.db.prepare('SELECT spoolId, payload FROM write_sessions').get()
      ctx.db.prepare('DELETE FROM tag_allocations WHERE spoolId = ?').run(row.spoolId)

      const beforeChanges = ctx.db.prepare('SELECT total_changes() AS c').get().c
      const reopened = await SpoolSnapTapRuntime.open(ctx)
      assert.equal(reopened.session.phase, 'SafetyStopped', `missingAllocation/ack=${ack}`)
      assert.equal(ctx.db.prepare('SELECT total_changes() AS c').get().c - beforeChanges, 0)
      assert.equal(ctx.db.prepare('SELECT payload FROM write_sessions WHERE spoolId = ?').get(row.spoolId).payload, row.payload)
      assert.equal(await reopened.retryRecovery(), false)
      assert.equal(reopened.session.phase, 'SafetyStopped')
    }

    // (b) side2 / dualTag mismatch on a single-tag AMS spool (both missing firstUid and matching firstUid with tagCount=1).
    for (const withFirstUid of [false, true]) {
      const ctx = makeCtx()
      const r = await SpoolSnapTapRuntime.open(ctx)
      const card = new FakeMifareTagIo('CUID')
      const res = await tap(r, r.write(request(Eco.AMS_COMPATIBLE, { variant: marine, settings: cu })), card)
      assert.equal(res.status, WriteStatus.Success)
      const spoolRow = ctx.db.prepare('SELECT spoolId FROM spool_records').get()
      const allocRow = ctx.db.prepare('SELECT uidHex FROM tag_allocations WHERE spoolId = ? AND side = 1').get(spoolRow.spoolId)
      const fakeSession = {
        sessionId: 'tamper-s2',
        operationId: 'tamper-s2-2',
        allocationRef: spoolRow.spoolId,
        sideIndex: 2,
        totalSides: 2,
        phase: 'AwaitingSideTwo',
        targetIdentity: allocRow.uidHex,
        firstUid: withFirstUid ? allocRow.uidHex : undefined,
        catalogVersion: catalog.upstreamCommit,
        serial: '123456',
        acknowledged: ack,
        params: {
          sourceTab: 0,
          variantId: marine.id,
          ecosystemId: Eco.AMS_COMPATIBLE,
          tagType: 'CUID',
          cuidAccessMode: 'REUSABLE_8F0787',
          dualTag: true,
          spoolWeightG: 1000
        }
      }
      const badPayload = JSON.stringify(fakeSession)
      ctx.db.prepare('INSERT OR REPLACE INTO write_sessions(spoolId, payload) VALUES (?, ?)').run(spoolRow.spoolId, badPayload)

      const beforeChanges = ctx.db.prepare('SELECT total_changes() AS c').get().c
      const reopened = await SpoolSnapTapRuntime.open(ctx)
      assert.equal(reopened.session.phase, 'SafetyStopped', `side2/ack=${ack}/firstUid=${withFirstUid}`)
      assert.equal(ctx.db.prepare('SELECT total_changes() AS c').get().c - beforeChanges, 0)
      assert.equal(ctx.db.prepare('SELECT payload FROM write_sessions WHERE spoolId = ?').get(spoolRow.spoolId).payload, badPayload)
      assert.equal(await reopened.retryRecovery(), false)
      assert.equal(reopened.session.phase, 'SafetyStopped')
    }

    // (c) non-AMS (OpenSpool) weightG mismatch between tag_allocations.weightG and write_sessions.params.spoolWeightG.
    {
      const ctx = makeCtx()
      const r = await SpoolSnapTapRuntime.open(ctx)
      const osTag = new FakeNtagTagIo(504)
      const osRes = await tap(r, r.write(request(Eco.OPEN_SPOOL, { variant: marine, customWeightG: 1000 })), osTag)
      assert.equal(osRes.status, WriteStatus.Success)
      const spoolRow = ctx.db.prepare('SELECT spoolId FROM spool_records').get()
      const allocRow = ctx.db.prepare('SELECT uidHex FROM tag_allocations WHERE spoolId = ? AND side = 1').get(spoolRow.spoolId)
      const badOsSession = {
        sessionId: 'tamper-os-weight',
        operationId: 'tamper-os-weight-1',
        allocationRef: spoolRow.spoolId,
        sideIndex: 1,
        totalSides: 1,
        phase: 'Completed',
        targetIdentity: allocRow.uidHex,
        committedOperation: 'tamper-os-weight-1',
        catalogVersion: catalog.upstreamCommit,
        serial: '654321',
        acknowledged: ack,
        params: {
          sourceTab: 0,
          variantId: marine.id,
          ecosystemId: Eco.OPEN_SPOOL,
          tagType: 'FUID',
          cuidAccessMode: 'REUSABLE_8F0787',
          dualTag: false,
          spoolWeightG: 250 // mismatches 1000g allocation!
        }
      }
      const badPayload = JSON.stringify(badOsSession)
      ctx.db.prepare('INSERT OR REPLACE INTO write_sessions(spoolId, payload) VALUES (?, ?)').run(spoolRow.spoolId, badPayload)

      const beforeChanges = ctx.db.prepare('SELECT total_changes() AS c').get().c
      const reopened = await SpoolSnapTapRuntime.open(ctx)
      assert.equal(reopened.session.phase, 'SafetyStopped', `nonAmsWeight/ack=${ack}`)
      assert.equal(ctx.db.prepare('SELECT total_changes() AS c').get().c - beforeChanges, 0)
      assert.equal(ctx.db.prepare('SELECT payload FROM write_sessions WHERE spoolId = ?').get(spoolRow.spoolId).payload, badPayload)
      assert.equal(await reopened.retryRecovery(), false)
      assert.equal(reopened.session.phase, 'SafetyStopped')
    }
  }
})

test('Gap 3 (#113): Pure intentId matching in retired_sector0 is immune to wall-clock skew (+60s, 0, -60s) and getAll() throw fallback', async t => {
  const cu = { ...defaults(), tagType: 'CUID', cuidAccessMode: 'REUSABLE_8F0787' }
  const orig = { ...defaults(), tagType: 'CUID', cuidAccessMode: 'ORIGINAL_878787' }
  const makeCtx = () => {
    const ctx = {
      resourceManager: {
        async getRawFileContent(name) { return readFileSync(join(assets, name.replace(/^rfid\//, ''))) }
      }
    }
    t.after(() => ctx.db?.close())
    return ctx
  }
  // Prepare a foreign Bambu dump once via a scratch runtime so we can clone identical cards with the same UID.
  const makeForeignClonePair = async () => {
    const scratchCtx = makeCtx()
    const sr = await SpoolSnapTapRuntime.open(scratchCtx)
    const proto = new FakeMifareTagIo('CUID')
    const w = await tap(sr, sr.write(request(Eco.AMS_COMPATIBLE, { variant: marine, settings: orig })), proto)
    assert.equal(w.status, WriteStatus.Success)
    const clone = () => {
      const c = new FakeMifareTagIo('CUID')
      for (let i = 0; i < 64; i++) c.blocks[i] = new Uint8Array(proto.blocks[i])
      return c
    }
    return { uidHex: w.uidHex, cardA: clone(), cardB: clone() }
  }

  for (const offset of [60000, 0, -60000]) {
    const label = `offset=${offset}`
    const ctx = makeCtx()
    const r = await SpoolSnapTapRuntime.open(ctx)
    await r.saveSettings(cu)
    const { uidHex, cardA, cardB } = await makeForeignClonePair()

    // 1. Card A wipes cleanly while BOTH journal.delete AND journal.put('Retired') fail -> SQLite retired_sector0 gets intentId_A.
    const realDel = r.journal.delete.bind(r.journal)
    const realPut = r.journal.put.bind(r.journal)
    r.journal.delete = async k => {
      if (k === 'sector0-recovery-' + uidHex) throw new Error('Delete blocked')
      return realDel(k)
    }
    r.journal.put = async (k, v) => {
      if (k === 'sector0-recovery-' + uidHex && typeof v === 'string' && v.includes('"Retired"')) {
        throw new Error('Retired tombstone blocked')
      }
      return realPut(k, v)
    }
    const inspA = await tap(r, r.inspect(Eco.AMS_COMPATIBLE), cardA)
    assert.equal(inspA?.canWipeCuid, true, label)
    assert.equal((await tap(r, r.manage(TagAction.Wipe, inspA, cu), cardA)).status, WriteStatus.Success, label)
    r.journal.delete = realDel
    r.journal.put = realPut

    // Confirm SQLite retired_sector0 has exact intentId_A and Preferences still has stale PreUnlockIntent_A.
    const retiredRows = ctx.db.prepare('SELECT intentId, uidHex FROM retired_sector0 WHERE uidHex = ?').all(uidHex)
    assert.equal(retiredRows.length, 1, label)
    const staleRaw = ctx.stores.get('spool_pending_writes').get('sector0-recovery-' + uidHex)
    assert.equal(JSON.parse(staleRaw).intentId, retiredRows[0].intentId, label)

    // 2. Restart right now (even under clock offset) MUST prune intentId_A cleanly to Idle!
    const realNow = Date.now
    try {
      Date.now = () => realNow() + offset
      const rPruned = await SpoolSnapTapRuntime.open(ctx)
      assert.equal(rPruned.session.phase, 'Idle', label)
      assert.equal(ctx.stores.get('spool_pending_writes').has('sector0-recovery-' + uidHex), false, label)

      // 3. Card B (SAME UID!) starts wipe at shifted clock (now + offset) and drops right after Block 3 #1 unlock!
      const inspB = await tap(rPruned, rPruned.inspect(Eco.AMS_COMPATIBLE), cardB)
      assert.equal(inspB?.canWipeCuid, true, label)
      const origW = cardB.writeSingleBlock.bind(cardB)
      const origA = cardB.authenticateSector.bind(cardB)
      let unlocked = false
      cardB.writeSingleBlock = async (b, data) => {
        await origW(b, data)
        if (b === 3) unlocked = true
      }
      cardB.authenticateSector = async (...args) => {
        if (unlocked) throw new Error('Card removed right after unlock')
        return origA(...args)
      }
      await tap(rPruned, rPruned.manage(TagAction.Wipe, inspB, cu), cardB)
      cardB.writeSingleBlock = origW
      cardB.authenticateSector = origA
      assert.equal(AccessBits.mode(cardB.blocks[3]), AccessBitMode.FACTORY_BLANK_FF0780, label)

      const newRaw = ctx.stores.get('spool_pending_writes').get('sector0-recovery-' + uidHex)
      assert.ok(newRaw, label)
      assert.notEqual(JSON.parse(newRaw).intentId, retiredRows[0].intentId, label)

      // 4. Restart MUST preserve Card B's genuine PreUnlockIntent (NEVER pruned by Card A's retired intentId_A!).
      const rAfterB = await SpoolSnapTapRuntime.open(ctx)
      assert.equal(rAfterB.session.phase, 'AwaitingRollbackRecovery', label)
      assert.equal(rAfterB.session.rollbackRecoveryUid, uidHex, label)
      assert.equal((await tap(rAfterB, rAfterB.recoverSector0Rollback(), cardB)).status, WriteStatus.Success, label)
      assert.equal(AccessBits.mode(cardB.blocks[3]), AccessBitMode.BAMBU_ORIGINAL_878787, label)
      assert.equal(rAfterB.session.phase, 'Idle', label)
    } finally {
      Date.now = realNow
    }
  }

  // 5. Also verify journal.getAll() throw during deletePreUnlockKey STILL records fallbackIntentId in retired_sector0!
  {
    const ctx = makeCtx()
    const r = await SpoolSnapTapRuntime.open(ctx)
    await r.saveSettings(cu)
    const { uidHex, cardA } = await makeForeignClonePair()
    const realGetAll = r.journal.getAll.bind(r.journal)
    let failGetAllOnRelease = false
    const realPut = r.journal.put.bind(r.journal)
    r.journal.put = async (k, v) => {
      await realPut(k, v)
      if (k === 'sector0-recovery-' + uidHex) failGetAllOnRelease = true
    }
    r.journal.getAll = async () => {
      if (failGetAllOnRelease) throw new Error('Transient getAll I/O error')
      return realGetAll()
    }
    const inspA = await tap(r, r.inspect(Eco.AMS_COMPATIBLE), cardA)
    assert.equal((await tap(r, r.manage(TagAction.Wipe, inspA, cu), cardA)).status, WriteStatus.Success)
    r.journal.getAll = realGetAll
    r.journal.put = realPut

    const retiredRows = ctx.db.prepare('SELECT intentId FROM retired_sector0 WHERE uidHex = ?').all(uidHex)
    assert.equal(retiredRows.length, 1)
    const reopened = await SpoolSnapTapRuntime.open(ctx)
    assert.equal(reopened.session.phase, 'Idle')
    assert.equal(ctx.stores.get('spool_pending_writes').has('sector0-recovery-' + uidHex), false)
  }

  // 6. Backward clock jump (-60s) between savePreUnlockSector0Intent and deletePreUnlockKey while delete fails
  //    and put('Retired') succeeds MUST clamp retiredAt >= createdAt so cold open converges cleanly to Idle!
  {
    const ctx = makeCtx()
    const r = await SpoolSnapTapRuntime.open(ctx)
    await r.saveSettings(cu)
    const { uidHex, cardA } = await makeForeignClonePair()
    const realNow = Date.now
    const realDel = r.journal.delete.bind(r.journal)
    const realPut = r.journal.put.bind(r.journal)
    let steppedBack = false
    r.journal.put = async (k, v) => {
      await realPut(k, v)
      if (k === 'sector0-recovery-' + uidHex && typeof v === 'string' && v.includes('"PreUnlockIntent"')) {
        steppedBack = true
      }
    }
    r.journal.delete = async k => {
      if (k === 'sector0-recovery-' + uidHex) throw new Error('Delete blocked during backward clock step')
      return realDel(k)
    }
    try {
      Date.now = () => steppedBack ? realNow() - 60000 : realNow()
      const inspA = await tap(r, r.inspect(Eco.AMS_COMPATIBLE), cardA)
      assert.equal((await tap(r, r.manage(TagAction.Wipe, inspA, cu), cardA)).status, WriteStatus.Success)
    } finally {
      Date.now = realNow
      r.journal.delete = realDel
      r.journal.put = realPut
    }
    const storedRetired = JSON.parse(ctx.stores.get('spool_pending_writes').get('sector0-recovery-' + uidHex))
    assert.equal(storedRetired.state, 'Retired')
    assert.ok(storedRetired.retiredAt >= storedRetired.createdAt)
    const reopened = await SpoolSnapTapRuntime.open(ctx)
    assert.equal(reopened.session.phase, 'Idle')
    assert.equal(ctx.stores.get('spool_pending_writes').has('sector0-recovery-' + uidHex), false)
  }
})

test('Gap 4 (#113): Pure operationId matching on foreign settled_wipes converges superseded wipes and is immune to wall-clock skew (+60s, 0, -60s)', async t => {
  const cu = { ...defaults(), tagType: 'CUID', cuidAccessMode: 'REUSABLE_8F0787' }
  const orig = { ...defaults(), tagType: 'CUID', cuidAccessMode: 'ORIGINAL_878787' }
  const makeCtx = () => {
    const ctx = {
      resourceManager: {
        async getRawFileContent(name) { return readFileSync(join(assets, name.replace(/^rfid\//, ''))) }
      }
    }
    t.after(() => ctx.db?.close())
    return ctx
  }
  const makeForeignClonePair = async () => {
    const scratchCtx = makeCtx()
    const sr = await SpoolSnapTapRuntime.open(scratchCtx)
    const proto = new FakeMifareTagIo('CUID')
    const w = await tap(sr, sr.write(request(Eco.AMS_COMPATIBLE, { variant: marine, settings: orig })), proto)
    assert.equal(w.status, WriteStatus.Success)
    const clone = () => {
      const c = new FakeMifareTagIo('CUID')
      for (let i = 0; i < 64; i++) c.blocks[i] = new Uint8Array(proto.blocks[i])
      return c
    }
    return { uidHex: w.uidHex, cardA: clone(), cardB: clone() }
  }
  const dropForeignWipe = async (r, f, ackNoPersist) => {
    const oldUid = hex(f.uid)
    const insp = await tap(r, r.inspect(Eco.AMS_COMPATIBLE), f)
    assert.equal(insp?.canWipeCuid, true)
    const origW = f.writeSingleBlock.bind(f)
    const origA = f.authenticateSector.bind(f)
    let switched = false
    f.writeSingleBlock = async (i, b) => {
      if (i === 0 && hex(b.slice(0, 4)) !== oldUid) {
        switched = true
        if (ackNoPersist) return
      }
      return origW(i, b)
    }
    f.authenticateSector = async (...args) => {
      if (switched && args[0] === 0) throw new Error('Lost field after block 0')
      return origA(...args)
    }
    try {
      const res = await tap(r, r.manage(TagAction.Wipe, insp, cu), f)
      assert.equal(res.status, WriteStatus.WipeVerificationPending)
    } finally {
      f.writeSingleBlock = origW
      f.authenticateSector = origA
    }
  }

  for (const offset of [60000, 0, -60000]) {
    const label = `offset=${offset}`
    const ctx = makeCtx()
    const r0 = await SpoolSnapTapRuntime.open(ctx)
    await r0.saveSettings(cu)
    const { uidHex, cardA, cardB } = await makeForeignClonePair()

    // 1. Foreign Card A has an earlier dropped wipe (opA0, block 0 did not persist), then re-wipe (opA1) succeeds
    //    with post-settlement delete('pending-wipes') flush() failing!
    await dropForeignWipe(r0, cardA, true)
    const opA0 = r0.pendingWipeVerifications()[0].operationId

    const r1 = await SpoolSnapTapRuntime.open(ctx)
    const realDel = r1.journal.delete.bind(r1.journal)
    const realFlush = r1.journal.flush.bind(r1.journal)
    let failDelFlush = false
    r1.journal.delete = async k => {
      await realDel(k)
      if (k === 'pending-wipes') failDelFlush = true
    }
    r1.journal.flush = async () => {
      if (failDelFlush) {
        failDelFlush = false
        throw new Error('Post-settlement foreign delete flush failure')
      }
      return realFlush()
    }
    const inspA = await tap(r1, r1.inspect(Eco.AMS_COMPATIBLE), cardA)
    assert.equal((await tap(r1, r1.manage(TagAction.Wipe, inspA, cu, opA0), cardA)).status, WriteStatus.Success, label)
    r1.journal.delete = realDel
    r1.journal.flush = realFlush

    // Both opA0 (superseded) and opA1 (current) must be recorded in settled_wipes by exact operationId!
    const settledRows = ctx.db.prepare('SELECT settlementKey, operationId FROM settled_wipes WHERE oldUidHex = ?').all(uidHex)
    assert.equal(settledRows.length, 2, label)
    assert.equal(settledRows.some(row => row.operationId === opA0 && row.settlementKey === 'op:' + opA0), true, label)

    // Restart converges [opA0, opA1] -> [] cleanly!
    const realNow = Date.now
    try {
      Date.now = () => realNow() + offset
      const r2 = await SpoolSnapTapRuntime.open(ctx)
      assert.deepEqual(r2.pendingWipeVerifications(), [], label)

      // 2. Now at shifted clock (now + offset), independent Foreign Card B (SAME UID!) drops wipe -> opB1.
      await dropForeignWipe(r2, cardB, false)
      const listAfterB = r2.pendingWipeVerifications()
      assert.equal(listAfterB.length, 1, label)
      const opB1 = listAfterB[0].operationId
      assert.equal(settledRows.some(row => row.operationId === opB1), false, label)

      // 3. Restart MUST preserve Card B's opB1 (NEVER wrongly pruned across +60s, 0, -60s clock skew!).
      const r3 = await SpoolSnapTapRuntime.open(ctx)
      assert.equal(r3.pendingWipeVerifications().length, 1, label)
      assert.equal(r3.pendingWipeVerifications()[0].operationId, opB1, label)

      // 4. Retapping Card B via verifyPendingWipe(opB1) succeeds and clears pendingWipes!
      assert.equal((await tap(r3, r3.verifyPendingWipe(opB1), cardB)).status, WriteStatus.Success, label)
      assert.deepEqual((await SpoolSnapTapRuntime.open(ctx)).pendingWipeVerifications(), [], label)
    } finally {
      Date.now = realNow
    }
  }
})

test('Round-6 (#120) Cross-Op Isolation: verifying foreign Card A NEVER clears Card B PreUnlockIntent/wipe-<uid> or settles Card B pending wipe across switched/unchanged/pre x fault x clock skew', async t => {
  const cu = { ...defaults(), tagType: 'CUID', cuidAccessMode: 'REUSABLE_8F0787' }
  const orig = { ...defaults(), tagType: 'CUID', cuidAccessMode: 'ORIGINAL_878787' }
  const jeans = catalog.variants.find(v => v.nameEn === 'Jeans Blue' && v.material === 'PLA-CF')
  const makeCtx = () => {
    const ctx = {
      resourceManager: {
        async getRawFileContent(name) { return readFileSync(join(assets, name.replace(/^rfid\//, ''))) }
      }
    }
    t.after(() => ctx.db?.close())
    return ctx
  }
  const dropWipe = async (r, f, ackNoPersist = false) => {
    const oldUid = hex(f.uid)
    const insp = await tap(r, r.inspect(Eco.AMS_COMPATIBLE), f)
    assert.equal(insp?.canWipeCuid, true)
    const origW = f.writeSingleBlock.bind(f)
    const origA = f.authenticateSector.bind(f)
    let switched = false
    f.writeSingleBlock = async (i, b) => {
      if (i === 0 && hex(b.slice(0, 4)) !== oldUid) {
        switched = true
        if (ackNoPersist) return
      }
      return origW(i, b)
    }
    f.authenticateSector = async (...args) => {
      if (switched && args[0] === 0) throw new Error('Lost field')
      return origA(...args)
    }
    try {
      const res = await tap(r, r.manage(TagAction.Wipe, insp, cu), f)
      assert.equal(res.status, WriteStatus.WipeVerificationPending)
    } finally {
      f.writeSingleBlock = origW
      f.authenticateSector = origA
    }
  }
  const dropAtBlock3Second = async (r, f) => {
    const insp = await tap(r, r.inspect(Eco.AMS_COMPATIBLE), f)
    assert.equal(insp?.canWipeCuid, true)
    const origW = f.writeSingleBlock.bind(f)
    const origA = f.authenticateSector.bind(f)
    let n = 0
    let lost = false
    f.writeSingleBlock = async (i, b) => {
      if (lost) throw new Error('Gone')
      await origW(i, b)
      if (i === 3 && ++n === 2) lost = true
    }
    f.authenticateSector = async (...args) => {
      if (lost) throw new Error('Gone')
      return origA(...args)
    }
    try {
      await tap(r, r.manage(TagAction.Wipe, insp, cu), f)
    } finally {
      f.writeSingleBlock = origW
      f.authenticateSector = origA
    }
  }

  for (const fault of [false, true]) {
    for (const offset of [60000, 0, -60000]) {
      for (const kind of ['switched', 'unchanged', 'pre']) {
        const label = `fault=${fault}/offset=${offset}/kind=${kind}`
        const ctx = makeCtx()
        const otherA = makeCtx()
        const otherB = makeCtx()
        let r = await SpoolSnapTapRuntime.open(ctx)
        await r.saveSettings(cu)
        const rA = await SpoolSnapTapRuntime.open(otherA)
        const rB = await SpoolSnapTapRuntime.open(otherB)
        const cardA = new FakeMifareTagIo('CUID')
        const cardB = new FakeMifareTagIo('CUID')
        const wA = await tap(rA, rA.write(request(Eco.AMS_COMPATIBLE, { variant: jeans, settings: orig })), cardA)
        const wB = await tap(rB, rB.write(request(Eco.AMS_COMPATIBLE, { variant: jeans, settings: orig })), cardB)
        assert.equal(wA.status, WriteStatus.Success, label)
        assert.equal(wB.status, WriteStatus.Success, label)
        assert.equal(wA.uidHex, wB.uidHex, label)
        const u = wA.uidHex
        const k = 'sector0-recovery-' + u

        const realNow = Date.now
        const T = realNow()
        try {
          Date.now = () => T
          await dropWipe(r, cardA, false)
          const [oldA] = r.pendingWipeVerifications()
          assert.equal(oldA.hasLocalRecord, false, label)

          Date.now = () => T + offset
          r = await SpoolSnapTapRuntime.open(ctx)
          if (kind === 'pre') await dropAtBlock3Second(r, cardB)
          else await dropWipe(r, cardB, kind === 'unchanged')

          r = await SpoolSnapTapRuntime.open(ctx)
          const store = ctx.stores.get('spool_pending_writes')
          const list = r.pendingWipeVerifications()
          const rawPre = store.get(k)
          if (kind === 'pre') {
            assert.equal(r.session.phase, 'AwaitingRollbackRecovery', label)
            assert.equal(JSON.parse(rawPre).state, 'PreUnlockIntent', label)
          } else {
            assert.equal(list.length, 2, label)
            assert.notEqual(list[1].operationId, oldA.operationId, label)
          }

          const j = r.journal
          const origDel = j.delete.bind(j)
          const origPut = j.put.bind(j)
          const origFlush = j.flush.bind(j)
          let armFlush = false
          if (fault && kind === 'pre') {
            j.delete = async key => { if (key === k) throw new Error('delete'); return origDel(key) }
            j.put = async (key, v) => { if (key === k && JSON.parse(v).state === 'Retired') throw new Error('Retired'); return origPut(key, v) }
          } else if (fault) {
            j.delete = async key => { await origDel(key); if (key === 'pending-wipes') armFlush = true }
            j.put = async (key, v) => { await origPut(key, v); if (key === 'pending-wipes' && JSON.parse(v).length === 1) armFlush = true }
            j.flush = async () => { if (armFlush) { armFlush = false; throw new Error('flush') } return origFlush() }
          }

          const bWritesBefore = cardB.writes.length
          const vA = await tap(r, r.verifyPendingWipe(oldA.operationId), cardA)
          assert.equal(vA.status, WriteStatus.Success, label)
          assert.equal(cardB.writes.length, bWritesBefore, label)

          const settledIds = ctx.db.prepare('SELECT operationId FROM settled_wipes').all().map(x => x.operationId)
          assert.equal(settledIds.length, 1, label)
          assert.equal(settledIds[0], oldA.operationId, label)

          const q = await SpoolSnapTapRuntime.open(ctx)
          if (kind === 'pre') {
            // Card B's PreUnlockIntent and wipe-<uid> MUST stay 100% intact; new writes MUST stay blocked!
            assert.equal(q.pendingWipeVerifications().length, 0, label)
            assert.equal(q.session.phase, 'AwaitingRollbackRecovery', label)
            assert.equal(store.get(k), rawPre, label)
            assert.equal(store.get('wipe-' + u), true, label)
            const retiredB = ctx.db.prepare('SELECT intentId FROM retired_sector0 WHERE intentId = ?').all(JSON.parse(rawPre).intentId)
            assert.equal(retiredB.length, 0, label)
            assert.equal((await q.write(request(Eco.OPEN_SPOOL))).detail, 'Busy', label)

            // Recovering Card B writes ONLY block 3, restores 878787, clears wipe-<uid>, and unblocks new writes!
            const recWritesBefore = cardB.writes.length
            const recB = await tap(q, q.recoverSector0Rollback(u), cardB)
            assert.equal(recB.status, WriteStatus.Success, label)
            assert.deepEqual(cardB.writes.slice(recWritesBefore), [3], label)
            assert.equal(AccessBits.mode(cardB.blocks[3]), AccessBitMode.BAMBU_ORIGINAL_878787, label)
            const viewB = await tap(q, q.inspect(Eco.AMS_COMPATIBLE), cardB)
            assert.equal(viewB?.canRestoreCuid, false, label)
            assert.equal(viewB?.canWipeCuid, true, label)
            assert.deepEqual([...store.keys()], [], label)
            assert.equal((await tap(q, q.write(request(Eco.OPEN_SPOOL)), new FakeNtagTagIo(504))).status, WriteStatus.Success, label)
          } else {
            // Card B's pending wipe MUST stay preserved (never settled by Card A's verifyPendingWipe)!
            assert.equal(settledIds.includes(list[1].operationId), false, label)
            assert.equal(q.pendingWipeVerifications().length, 1, label)
            assert.equal(q.pendingWipeVerifications()[0].operationId, list[1].operationId, label)
            const vB = await tap(q, q.verifyPendingWipe(list[1].operationId), cardB)
            if (kind === 'switched') {
              assert.equal(vB.status, WriteStatus.Success, label)
              assert.equal((await SpoolSnapTapRuntime.open(ctx)).pendingWipeVerifications().length, 0, label)
            } else {
              assert.equal(vB.status, WriteStatus.WipeVerificationPending, label)
              assert.equal(vB.detail, 'Tag still reports old UID', label)
              assert.equal((await SpoolSnapTapRuntime.open(ctx)).pendingWipeVerifications().length, 1, label)
            }
          }
        } finally {
          Date.now = realNow
        }
      }
    }
  }
})

test('Round-6 (#120) Readback P2: journal.getAll() throw + -60s backward clock step clamps SQLite retired_sector0.retiredAt >= createdAt for both wipe and overwrite', async t => {
  const cu = { ...defaults(), tagType: 'CUID', cuidAccessMode: 'REUSABLE_8F0787' }
  const orig = { ...defaults(), tagType: 'CUID', cuidAccessMode: 'ORIGINAL_878787' }
  const green = catalog.variants.find(v => v.nameEn === 'Bambu Green' && v.material === 'PLA Basic')
  const makeCtx = () => {
    const ctx = {
      resourceManager: {
        async getRawFileContent(name) { return readFileSync(join(assets, name.replace(/^rfid\//, ''))) }
      }
    }
    t.after(() => ctx.db?.close())
    return ctx
  }

  for (const mode of ['wipe', 'over']) {
    const ctx = makeCtx()
    const other = makeCtx()
    const r = await SpoolSnapTapRuntime.open(ctx)
    await r.saveSettings(cu)
    const rOther = await SpoolSnapTapRuntime.open(other)
    const f = new FakeMifareTagIo('CUID')
    const init = await tap(rOther, rOther.write(request(Eco.AMS_COMPATIBLE, { variant: marine, settings: orig })), f)
    assert.equal(init.status, WriteStatus.Success, mode)
    const u = init.uidHex
    const k = 'sector0-recovery-' + u

    const realNow = Date.now
    const T = realNow()
    let clock = T
    let pre
    let getAllThrows = 0
    const origPut = r.journal.put.bind(r.journal)
    const origGetAll = r.journal.getAll.bind(r.journal)
    r.journal.put = async (key, v) => {
      await origPut(key, v)
      if (key === k && typeof v === 'string' && JSON.parse(v).state === 'PreUnlockIntent') {
        pre = JSON.parse(v)
        clock = T - 60000
      }
    }
    r.journal.getAll = async () => {
      if (pre && getAllThrows === 0) {
        getAllThrows++
        throw new Error('Transient getAll read failure')
      }
      return origGetAll()
    }
    try {
      Date.now = () => clock
      if (mode === 'wipe') {
        const insp = await tap(r, r.inspect(Eco.AMS_COMPATIBLE), f)
        assert.equal((await tap(r, r.manage(TagAction.Wipe, insp, cu), f)).status, WriteStatus.Success, mode)
      } else {
        const prompt = await tap(r, r.write(request(Eco.AMS_COMPATIBLE, { variant: green, settings: cu })), f)
        assert.equal(prompt.status, WriteStatus.RequiresOverwriteConfirmation, mode)
        const ow = await tap(r, r.write(request(Eco.AMS_COMPATIBLE, { variant: green, settings: cu, confirmedUid: u })), f)
        assert.equal(ow.status, WriteStatus.Success, mode)
      }
    } finally {
      Date.now = realNow
      r.journal.put = origPut
      r.journal.getAll = origGetAll
    }
    assert.equal(getAllThrows, 1, mode)
    const rows = ctx.db.prepare('SELECT intentId, retiredAt FROM retired_sector0 WHERE uidHex = ?').all(u)
    assert.equal(rows.length, 1, mode)
    assert.equal(rows[0].intentId, pre.intentId, mode)
    assert.ok(rows[0].retiredAt >= pre.createdAt, `${mode}: ${rows[0].retiredAt} < ${pre.createdAt}`)
    const reopened = await SpoolSnapTapRuntime.open(ctx)
    assert.equal(reopened.session.phase, 'Idle', mode)
    assert.equal(ctx.stores.get('spool_pending_writes').has(k), false, mode)
  }
})

test('Round-7 (#123) Active Foreign Wipe Isolation: plain manage(Wipe) on foreign Card B NEVER settles pending foreign Card A across 12 fault x offset x unchanged combos', async t => {
  const cu = { ...defaults(), tagType: 'CUID', cuidAccessMode: 'REUSABLE_8F0787' }
  const orig = { ...defaults(), tagType: 'CUID', cuidAccessMode: 'ORIGINAL_878787' }
  const jeans = catalog.variants.find(v => v.nameEn === 'Jeans Blue' && v.material === 'PLA-CF')
  const makeCtx = () => {
    const ctx = {
      resourceManager: {
        async getRawFileContent(name) { return readFileSync(join(assets, name.replace(/^rfid\//, ''))) }
      }
    }
    t.after(() => ctx.db?.close())
    return ctx
  }
  const dropWipe = async (r, f, ackNoPersist) => {
    const oldUid = hex(f.uid)
    const insp = await tap(r, r.inspect(Eco.AMS_COMPATIBLE), f)
    assert.equal(insp?.canWipeCuid, true)
    const origW = f.writeSingleBlock.bind(f)
    const origA = f.authenticateSector.bind(f)
    let switched = false
    f.writeSingleBlock = async (i, b) => {
      if (i === 0 && hex(b.slice(0, 4)) !== oldUid) {
        switched = true
        if (ackNoPersist) return
      }
      return origW(i, b)
    }
    f.authenticateSector = async (...args) => {
      if (switched && args[0] === 0) throw new Error('Lost field')
      return origA(...args)
    }
    try {
      const res = await tap(r, r.manage(TagAction.Wipe, insp, cu), f)
      assert.equal(res.status, WriteStatus.WipeVerificationPending)
    } finally {
      f.writeSingleBlock = origW
      f.authenticateSector = origA
    }
  }

  for (const fault of [false, true]) {
    for (const offset of [60000, 0, -60000]) {
      for (const unchanged of [false, true]) {
        const label = `fault=${fault}/offset=${offset}/unchanged=${unchanged}`
        const ctx = makeCtx()
        const otherA = makeCtx()
        const otherB = makeCtx()
        let r = await SpoolSnapTapRuntime.open(ctx)
        await r.saveSettings(cu)
        const rA = await SpoolSnapTapRuntime.open(otherA)
        const rB = await SpoolSnapTapRuntime.open(otherB)
        const cardA = new FakeMifareTagIo('CUID')
        const cardB = new FakeMifareTagIo('CUID')
        const wA = await tap(rA, rA.write(request(Eco.AMS_COMPATIBLE, { variant: jeans, settings: orig })), cardA)
        const wB = await tap(rB, rB.write(request(Eco.AMS_COMPATIBLE, { variant: jeans, settings: orig })), cardB)
        assert.equal(wA.uidHex, wB.uidHex, label)
        const u = wA.uidHex

        const realNow = Date.now
        const T = realNow()
        try {
          Date.now = () => T
          await dropWipe(r, cardA, unchanged)
          const [oldA] = r.pendingWipeVerifications()
          assert.equal(oldA.hasLocalRecord, false, label)

          Date.now = () => T + offset
          r = await SpoolSnapTapRuntime.open(ctx)
          const j = r.journal
          const origPut = j.put.bind(j)
          const origFlush = j.flush.bind(j)
          let armFlush = false
          let hit = 0
          if (fault) {
            j.put = async (key, v) => {
              await origPut(key, v)
              if (key === 'pending-wipes' && JSON.parse(v).length === 1) armFlush = true
            }
            j.flush = async () => {
              if (armFlush) { armFlush = false; hit++; throw new Error('Post-settlement flush failure') }
              return origFlush()
            }
          }

          // Plain manage(Wipe) on independent foreign Card B (no supersedeOperationId)!
          const inspB = await tap(r, r.inspect(Eco.AMS_COMPATIBLE), cardB)
          assert.equal(inspB?.canWipeCuid, true, label)
          const wipeB = await tap(r, r.manage(TagAction.Wipe, inspB, cu), cardB)
          assert.equal(wipeB.status, WriteStatus.Success, label)
          if (fault) assert.equal(hit, 1, label)

          // settled_wipes MUST contain ONLY Card B's new operationId (NEVER oldA.operationId)!
          const settledIds = ctx.db.prepare('SELECT operationId FROM settled_wipes').all().map(x => x.operationId)
          assert.equal(settledIds.length, 1, label)
          assert.equal(settledIds.includes(oldA.operationId), false, label)
          // wipe-<oldUid> MUST stay preserved while Card A is still pending!
          assert.equal(ctx.stores.get('spool_pending_writes').get('wipe-' + u), true, label)

          // Restart MUST keep Card A pending (even when post-settlement flush failed on Card B)!
          const q = await SpoolSnapTapRuntime.open(ctx)
          assert.equal(q.pendingWipeVerifications().length, 1, label)
          assert.equal(q.pendingWipeVerifications()[0].operationId, oldA.operationId, label)

          // Card A remains 100% verifiable according to its actual physical state!
          const vA = await tap(q, q.verifyPendingWipe(oldA.operationId), cardA)
          if (!unchanged) {
            assert.equal(vA.status, WriteStatus.Success, label)
            const q2 = await SpoolSnapTapRuntime.open(ctx)
            assert.equal(q2.pendingWipeVerifications().length, 0, label)
            assert.equal(ctx.stores.get('spool_pending_writes').has('wipe-' + u), false, label)
          } else {
            assert.equal(vA.status, WriteStatus.WipeVerificationPending, label)
            assert.equal(vA.detail, 'Tag still reports old UID', label)
            assert.equal((await SpoolSnapTapRuntime.open(ctx)).pendingWipeVerifications().length, 1, label)
          }
        } finally {
          Date.now = realNow
        }
      }
    }
  }
})

test('Round-7 (#123) timecheck: preUnlockCreatedAt preserves retiredAt >= pre.createdAt across all getAll failAt=[1..6,0] with -60s backward clock jump', async t => {
  const cu = { ...defaults(), tagType: 'CUID', cuidAccessMode: 'REUSABLE_8F0787' }
  const orig = { ...defaults(), tagType: 'CUID', cuidAccessMode: 'ORIGINAL_878787' }
  const makeCtx = () => {
    const ctx = {
      resourceManager: {
        async getRawFileContent(name) { return readFileSync(join(assets, name.replace(/^rfid\//, ''))) }
      }
    }
    t.after(() => ctx.db?.close())
    return ctx
  }

  for (const failAt of [1, 2, 3, 4, 5, 6, 0]) {
    const label = `failAt=${failAt}`
    const ctx = makeCtx()
    const other = makeCtx()
    const r = await SpoolSnapTapRuntime.open(ctx)
    await r.saveSettings(cu)
    const rOther = await SpoolSnapTapRuntime.open(other)
    const f = new FakeMifareTagIo('CUID')
    const init = await tap(rOther, rOther.write(request(Eco.AMS_COMPATIBLE, { variant: marine, settings: orig })), f)
    assert.equal(init.status, WriteStatus.Success, label)
    const u = init.uidHex
    const k = 'sector0-recovery-' + u

    const realNow = Date.now
    const T = realNow()
    let clock = T
    let pre
    let callsAfterPre = 0
    const origPut = r.journal.put.bind(r.journal)
    const origGetAll = r.journal.getAll.bind(r.journal)
    const origDel = r.journal.delete.bind(r.journal)
    r.journal.put = async (key, v) => {
      await origPut(key, v)
      if (key === k && typeof v === 'string' && JSON.parse(v).state === 'PreUnlockIntent') {
        pre = JSON.parse(v)
        clock = T - 60000
      }
    }
    r.journal.getAll = async () => {
      if (pre && failAt > 0 && ++callsAfterPre === failAt) {
        throw new Error('Injected getAll failure #' + failAt)
      }
      return origGetAll()
    }
    r.journal.delete = async key => {
      if (failAt === 0 && key === k) throw new Error('Persistent delete failure')
      return origDel(key)
    }
    try {
      Date.now = () => clock
      const insp = await tap(r, r.inspect(Eco.AMS_COMPATIBLE), f)
      assert.equal((await tap(r, r.manage(TagAction.Wipe, insp, cu), f)).status, WriteStatus.Success, label)
    } finally {
      Date.now = realNow
      r.journal.put = origPut
      r.journal.getAll = origGetAll
      r.journal.delete = origDel
    }
    assert.ok(pre?.intentId, label)
    const rows = ctx.db.prepare('SELECT intentId, retiredAt FROM retired_sector0 WHERE uidHex = ?').all(u)
    for (const row of rows) {
      assert.equal(row.intentId, pre.intentId, label)
      assert.ok(row.retiredAt >= pre.createdAt, `${label}: retiredAt=${row.retiredAt} < createdAt=${pre.createdAt}`)
    }
    const reopened = await SpoolSnapTapRuntime.open(ctx)
    assert.equal(reopened.session.phase, 'Idle', label)
    assert.equal(ctx.stores.get('spool_pending_writes').has(k), false, label)
  }
})

test('Round-8 (#127) 3-state journal atomic rollback: getAll()+flush() double-fault NEVER deletes pending-wipes across verifyA/wipeB x getFault x flushFault x switched/unchanged + clock skew + retryRecovery', async t => {
  const cu = { ...defaults(), tagType: 'CUID', cuidAccessMode: 'REUSABLE_8F0787' }
  const orig = { ...defaults(), tagType: 'CUID', cuidAccessMode: 'ORIGINAL_878787' }
  const jeans = catalog.variants.find(v => v.nameEn === 'Jeans Blue' && v.material === 'PLA-CF')
  const makeCtx = () => {
    const ctx = {
      resourceManager: {
        async getRawFileContent(name) { return readFileSync(join(assets, name.replace(/^rfid\//, ''))) }
      }
    }
    t.after(() => ctx.db?.close())
    return ctx
  }
  const makeFreshForeign = async () => {
    const sc = makeCtx()
    const sr = await SpoolSnapTapRuntime.open(sc)
    const f = new FakeMifareTagIo('CUID')
    const w = await tap(sr, sr.write(request(Eco.AMS_COMPATIBLE, { variant: jeans, settings: orig })), f)
    assert.equal(w.status, WriteStatus.Success)
    return f
  }
  const dropWipe = async (r, f, kind) => {
    const oldUid = hex(f.uid)
    const insp = await tap(r, r.inspect(Eco.AMS_COMPATIBLE), f)
    assert.equal(insp?.canWipeCuid, true)
    const origW = f.writeSingleBlock.bind(f)
    const origA = f.authenticateSector.bind(f)
    let switched = false
    f.writeSingleBlock = async (i, b) => {
      if (i === 0 && hex(b.slice(0, 4)) !== oldUid) {
        switched = true
        if (kind === 'unchanged') return
      }
      return origW(i, b)
    }
    f.authenticateSector = async (...args) => {
      if (switched && args[0] === 0) throw new Error('Lost field')
      return origA(...args)
    }
    try {
      const res = await tap(r, r.manage(TagAction.Wipe, insp, cu), f)
      assert.equal(res.status, WriteStatus.WipeVerificationPending)
    } finally {
      f.writeSingleBlock = origW
      f.authenticateSector = origA
    }
  }

  // Part 1: Full 16-combo matrix (verifyA/wipeB x getFault x flushFault x switched/unchanged).
  for (const path of ['verifyA', 'wipeB']) {
    for (const getFault of [false, true]) {
      for (const flushFault of [false, true]) {
        for (const kind of ['switched', 'unchanged']) {
          const label = `${path}/get=${getFault}/flush=${flushFault}/${kind}`
          const ctx = makeCtx()
          let r = await SpoolSnapTapRuntime.open(ctx)
          await r.saveSettings(cu)
          const a = await makeFreshForeign()
          const b = await makeFreshForeign()
          const u = hex(a.uid)
          assert.equal(u, hex(b.uid), label)

          await dropWipe(r, a, path === 'wipeB' ? kind : 'switched')
          const [A] = r.pendingWipeVerifications()
          r = await SpoolSnapTapRuntime.open(ctx)
          if (path === 'verifyA') {
            await dropWipe(r, b, kind)
            r = await SpoolSnapTapRuntime.open(ctx)
          }
          const other = path === 'wipeB' ? A : r.pendingWipeVerifications()[1]
          const otherCard = path === 'wipeB' ? a : b
          const store = ctx.stores.get('spool_pending_writes')
          const j = r.journal
          const origGet = j.getAll.bind(j)
          const origPut = j.put.bind(j)
          const origDel = j.delete.bind(j)
          const origFlush = j.flush.bind(j)
          const settledCount = () => ctx.db.prepare('SELECT COUNT(*) AS n FROM settled_wipes').get().n
          let reads = 0
          let deletes = 0
          let flushFailures = 0
          let armed = false
          let stable = new Map(store)
          j.getAll = async () => {
            if (settledCount() === 1 && ++reads === 2 && getFault) throw new Error('snapshot')
            return origGet()
          }
          j.put = async (k, v) => {
            await origPut(k, v)
            if (k === 'pending-wipes' && settledCount() === 1 && JSON.parse(v).length === 1) armed = true
          }
          j.delete = async k => {
            if (k === 'pending-wipes') deletes++
            return origDel(k)
          }
          j.flush = async () => {
            if (armed && flushFault && flushFailures === 0) {
              flushFailures++
              throw new Error('flush')
            }
            await origFlush()
            stable = new Map(store)
          }

          let res
          if (path === 'wipeB') {
            const inspB = await tap(r, r.inspect(Eco.AMS_COMPATIBLE), b)
            res = await tap(r, r.manage(TagAction.Wipe, inspB, cu), b)
          } else {
            res = await tap(r, r.verifyPendingWipe(A.operationId), a)
          }
          assert.equal(res.status, WriteStatus.Success, label)
          assert.equal(reads, 2, label)
          assert.equal(flushFailures, Number(flushFault), label)
          assert.equal(deletes, 0, label)
          assert.deepEqual(r.pendingWipeVerifications(), [other], label)
          assert.equal(JSON.parse(store.get('pending-wipes') ?? '[]').length, flushFault ? 2 : 1, label)

          // Subsequent unrelated OpenSpool write flushes Preferences cleanly without erasing other!
          assert.equal((await tap(r, r.write(request(Eco.OPEN_SPOOL)), new FakeNtagTagIo(504))).status, WriteStatus.Success, label)
          ctx.stores.set('spool_pending_writes', new Map(stable))
          const q = await SpoolSnapTapRuntime.open(ctx)
          assert.deepEqual(q.pendingWipeVerifications(), [other], label)
          assert.equal(ctx.stores.get('spool_pending_writes').get('wipe-' + u), true, label)

          const vOther = await tap(q, q.verifyPendingWipe(other.operationId), otherCard)
          if (kind === 'switched') {
            assert.equal(vOther.status, WriteStatus.Success, label)
            assert.deepEqual((await SpoolSnapTapRuntime.open(ctx)).pendingWipeVerifications(), [], label)
            assert.equal(ctx.stores.get('spool_pending_writes').has('wipe-' + u), false, label)
          } else {
            assert.equal(vOther.status, WriteStatus.WipeVerificationPending, label)
            assert.equal(vOther.detail, 'Tag still reports old UID', label)
            assert.deepEqual((await SpoolSnapTapRuntime.open(ctx)).pendingWipeVerifications(), [other], label)
            assert.equal(ctx.stores.get('spool_pending_writes').get('wipe-' + u), true, label)
          }
        }
      }
    }
  }

  // Part 2: Double-fault across +60000 / 0 / -60000 ms clock offsets + retryRecovery()!
  for (const offset of [60000, 0, -60000]) {
    for (const kind of ['switched', 'unchanged']) {
      const label = `doubleFault/offset=${offset}/${kind}`
      const ctx = makeCtx()
      const realNow = Date.now
      const T = realNow()
      try {
        Date.now = () => T
        let r = await SpoolSnapTapRuntime.open(ctx)
        await r.saveSettings(cu)
        const a = await makeFreshForeign()
        const b = await makeFreshForeign()
        const u = hex(a.uid)
        await dropWipe(r, a, kind)
        const [A] = r.pendingWipeVerifications()

        Date.now = () => T + offset
        r = await SpoolSnapTapRuntime.open(ctx)
        const store = ctx.stores.get('spool_pending_writes')
        const j = r.journal
        const origGet = j.getAll.bind(j)
        const origPut = j.put.bind(j)
        const origDel = j.delete.bind(j)
        const origFlush = j.flush.bind(j)
        const settledCount = () => ctx.db.prepare('SELECT COUNT(*) AS n FROM settled_wipes').get().n
        let reads = 0
        let deletes = 0
        let armed = false
        let failedFlush = false
        j.getAll = async () => {
          if (settledCount() === 1 && ++reads === 2) throw new Error('snapshot')
          return origGet()
        }
        j.put = async (k, v) => {
          await origPut(k, v)
          if (k === 'pending-wipes' && settledCount() === 1 && JSON.parse(v).length === 1) armed = true
        }
        j.delete = async k => {
          if (k === 'pending-wipes') deletes++
          return origDel(k)
        }
        j.flush = async () => {
          if (armed && !failedFlush) { failedFlush = true; throw new Error('flush') }
          return origFlush()
        }
        const inspB = await tap(r, r.inspect(Eco.AMS_COMPATIBLE), b)
        assert.equal((await tap(r, r.manage(TagAction.Wipe, inspB, cu), b)).status, WriteStatus.Success, label)
        j.getAll = origGet
        j.put = origPut
        j.delete = origDel
        j.flush = origFlush

        assert.equal(deletes, 0, label)
        assert.equal(await r.retryRecovery(), true, label)
        assert.deepEqual(r.pendingWipeVerifications(), [A], label)
        assert.equal(store.get('wipe-' + u), true, label)
      } finally {
        Date.now = realNow
      }
    }
  }
})

test('Round-9 (#130) savePreUnlockSector0Intent requires readable snapshot & protects existing recovery records across 16 externalCuid/localFuid x wipe/overwrite x readFault x flushFault combos', async t => {
  const cu = { ...defaults(), tagType: 'CUID', cuidAccessMode: 'REUSABLE_8F0787' }
  const orig = { ...cu, cuidAccessMode: 'ORIGINAL_878787' }
  const jeans = catalog.variants.find(v => v.nameEn === 'Jeans Blue' && v.material === 'PLA-CF')
  const green = catalog.variants.find(v => v.nameEn === 'Bambu Green' && v.material === 'PLA Basic')
  const makeCtx = () => {
    const ctx = {
      resourceManager: {
        async getRawFileContent(name) { return readFileSync(join(assets, name.replace(/^rfid\//, ''))) }
      }
    }
    t.after(() => ctx.db?.close())
    return ctx
  }
  const makeFreshForeign = async () => {
    const sc = makeCtx()
    const sr = await SpoolSnapTapRuntime.open(sc)
    const f = new FakeMifareTagIo('CUID')
    const w = await tap(sr, sr.write(request(Eco.AMS_COMPATIBLE, { variant: jeans, settings: orig })), f)
    assert.equal(w.status, WriteStatus.Success)
    return f
  }

  // Part 1: Full 16-combo matrix (externalCuid/localFuid x wipe/overwrite x readFault x flushFault).
  for (const variant of ['externalCuid', 'localFuid']) {
    for (const op of ['wipe', 'overwrite']) {
      for (const readFault of [false, true]) {
        for (const flushFault of [false, true]) {
          const label = `${variant}/${op}/read=${readFault}/flush=${flushFault}`
          const ctx = makeCtx()
          const r = await SpoolSnapTapRuntime.open(ctx)
          await r.saveSettings(cu)
          let a
          if (variant === 'externalCuid') {
            a = await makeFreshForeign()
          } else {
            a = new FakeMifareTagIo('FUID')
            const init = await tap(r, r.write(request(Eco.AMS_COMPATIBLE, {
              variant: marine, settings: op === 'wipe' ? orig : defaults()
            })), a)
            assert.equal(init.status, WriteStatus.Success, label)
          }
          const u = hex(a.uid)
          const flag = 'wipe-' + u
          const k = 'sector0-recovery-' + u
          const writesBefore = a.writes.length

          let prompt
          if (op === 'overwrite') {
            prompt = await tap(r, r.write(request(Eco.AMS_COMPATIBLE, { variant: green, settings: cu })), a)
            assert.equal(prompt.status, WriteStatus.RequiresOverwriteConfirmation, label)
          } else {
            prompt = await tap(r, r.inspect(Eco.AMS_COMPATIBLE), a)
            assert.equal(prompt?.canWipeCuid, true, label)
          }

          const store = ctx.stores.get('spool_pending_writes')
          assert.equal(store.has(k), false, label)
          const j = r.journal
          const origGet = j.getAll.bind(j)
          const origPut = j.put.bind(j)
          const origFlush = j.flush.bind(j)
          let prePutCount = 0
          let reads = 0
          let readHits = 0
          let flushHits = 0
          let stable = new Map(store)
          j.getAll = async () => {
            if (++reads === 1 && readFault) {
              readHits++
              throw new Error('getAll')
            }
            return origGet()
          }
          j.put = async (key, v) => {
            await origPut(key, v)
            if (key === k && typeof v === 'string' && JSON.parse(v).state === 'PreUnlockIntent') {
              prePutCount++
            }
          }
          j.flush = async () => {
            if (prePutCount > 0 && flushFault && flushHits === 0) {
              flushHits++
              throw new Error('flush')
            }
            await origFlush()
            stable = new Map(store)
          }

          const x = op === 'wipe'
            ? await tap(r, r.manage(TagAction.Wipe, prompt, cu), a)
            : await tap(r, r.write(request(Eco.AMS_COMPATIBLE, { variant: green, settings: cu, confirmedUid: prompt.uidHex })), a)

          j.getAll = origGet
          j.put = origPut
          j.flush = origFlush

          assert.equal(readHits, Number(readFault), label)
          if (readFault) {
            // Aborts strictly BEFORE put(k, PreUnlockIntent) -> 0 cache mutation, 0 RF writes, 0 flush hit!
            assert.equal(prePutCount, 0, label)
            assert.equal(flushHits, 0, label)
            assert.equal(x.status, WriteStatus.Error, label)
            assert.equal(a.writes.length, writesBefore, label)
            assert.equal(AccessBits.mode(a.blocks[3]), AccessBitMode.BAMBU_ORIGINAL_878787, label)
            assert.equal(hex(a.uid), u, label)
            assert.equal(ctx.db.prepare('SELECT COUNT(*) AS n FROM retired_sector0').get().n, 0, label)
          } else if (flushFault) {
            // Snapshot confirmed absent -> put ran, flush threw, rollback deleted k cleanly -> 0 RF writes!
            assert.equal(prePutCount, 1, label)
            assert.equal(flushHits, 1, label)
            assert.equal(x.status, WriteStatus.Error, label)
            assert.equal(a.writes.length, writesBefore, label)
            assert.equal(AccessBits.mode(a.blocks[3]), AccessBitMode.BAMBU_ORIGINAL_878787, label)
            assert.equal(hex(a.uid), u, label)
            assert.equal(ctx.db.prepare('SELECT COUNT(*) AS n FROM retired_sector0').get().n, 0, label)
          }

          // Subsequent unrelated OpenSpool write succeeds and never flushes a phantom recovery key!
          assert.equal(store.has(k), false, label)
          assert.equal((await tap(r, r.write(request(Eco.OPEN_SPOOL)), new FakeNtagTagIo(504))).status, WriteStatus.Success, label)
          stable = new Map(store)
          assert.equal(stable.has(k), false, label)
          assert.equal(stable.has(flag), false, label)

          // Reopening from last flushed snapshot is cleanly Idle and allows OpenSpool write without original card!
          ctx.stores.set('spool_pending_writes', new Map(stable))
          const q = await SpoolSnapTapRuntime.open(ctx)
          assert.equal(q.session.phase, 'Idle', label)
          assert.equal(await q.retryRecovery(), true, label)
          assert.equal(q.session.phase, 'Idle', label)
          assert.equal((await tap(q, q.write(request(Eco.OPEN_SPOOL)), new FakeNtagTagIo(504))).status, WriteStatus.Success, label)
        }
      }
    }
  }

  // Part 2: Already-present active RollbackFailed or distinct PreUnlockIntent on disk is NEVER overwritten or deleted!
  for (const existingState of ['RollbackFailed', 'PreUnlockIntent']) {
    for (const mode of ['normal', 'readFault', 'flushFault']) {
      const label = `protect/${existingState}/${mode}`
      const ctx = makeCtx()
      const r = await SpoolSnapTapRuntime.open(ctx)
      const uid = 'A1B2C3D4'
      const k = 'sector0-recovery-' + uid
      const existingRaw = JSON.stringify({
        intentId: 's0-existing-intent',
        uidHex: uid,
        accessMode: AccessBitMode.BAMBU_ORIGINAL_878787,
        gpb: 105,
        state: existingState,
        createdAt: Date.now()
      })
      const store = ctx.stores.get('spool_pending_writes')
      store.set(k, existingRaw)

      const j = r.journal
      const origGet = j.getAll.bind(j)
      const origFlush = j.flush.bind(j)
      if (mode === 'readFault') j.getAll = async () => { throw new Error('getAll') }
      if (mode === 'flushFault') j.flush = async () => { throw new Error('flush') }

      await assert.rejects(() => r.savePreUnlockSector0Intent({
        uidHex: uid,
        originalAccessMode: AccessBitMode.CUID_REUSABLE_8F0787,
        originalGpb: 105,
        alreadyUnlocked: false
      }), label)
      j.getAll = origGet
      j.flush = origFlush
      assert.equal(store.get(k), existingRaw, label)
    }
  }
})

function equalBytes(a, b) {
  if (a.length !== b.length) return false
  for (let i = 0; i < a.length; i++) if (a[i] !== b[i]) return false
  return true
}
