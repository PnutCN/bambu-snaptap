// SPDX-License-Identifier: GPL-3.0-or-later
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { relationalStore, preferences } from '@kit.ArkData'
import { fixture } from './fixtures.mjs'
import { InMemorySettingsStore, HarmonyPreferencesSettingsStore,
  defaultSettings } from '../../entry/src/main/ets/domain/SettingsModels.ets'
import { HarmonyRdbSpoolLedger, InMemorySpoolLedger } from '../../entry/src/main/ets/domain/SpoolLedgerModels.ets'
import { UidAllocator } from '../../entry/src/main/ets/domain/UidAllocator.ets'

const pair = [[0, 'AACCEE00', 10, 1000], [1, 'AACCEE01', 10, 1000]]
const lone = [2, 'AACCEE02', 20, 250]

test('Settings default to AMS_COMPATIBLE and FUID, persist snapshots and recover corrupt preferences', async () => {
  const ctx = {}
  for (const store of [new InMemorySettingsStore(), new HarmonyPreferencesSettingsStore(ctx)]) {
    const settings = await store.getSettings()
    assert.deepEqual(settings, { selectedEcosystemId: 'AMS_COMPATIBLE', tagType: 'FUID',
      cuidAccessMode: 'REUSABLE_8F0787', soundEnabled: true, hapticsEnabled: true,
      confirmFullLockCuid: true, unsupportedMifareHardware: false })
    settings.tagType = 'CUID'
    assert.equal((await store.getSettings()).tagType, 'FUID')
    await store.saveSettings(settings)
    settings.tagType = 'FUID'
    assert.equal((await store.getSettings()).tagType, 'CUID')
  }
  assert.ok(ctx.flushed)
  const reopened = new HarmonyPreferencesSettingsStore(ctx)
  assert.equal((await reopened.getSettings()).tagType, 'CUID')
  ctx.values.set('settings', '{')
  assert.deepEqual(await reopened.getSettings(), defaultSettings())
})

for (const backend of ['memory', 'SQLite']) {
  const create = ctx => backend === 'memory' ? new InMemorySpoolLedger() : new HarmonyRdbSpoolLedger(ctx)
  test(backend + ' reserves factory pairs and keeps a shared tray busy until both sides are reclaimed', async t => {
    const ctx = {}
    t.after(() => ctx.db?.close())
    const ledger = create(ctx)
    const alloc = new UidAllocator(ledger)
    const v = fixture([...pair, lone])
    const cap = await alloc.computeCapacity(v)
    assert.equal(cap.freeNaturalPairs, 1)
    assert.equal(cap.freeSingletons, 1)
    assert.equal(cap.maxNewDualTagSpools, 1)
    assert.equal(cap.maxNewSingleTagSpools, 2)
    const plan = await alloc.planAndReserveSpool(v, 2, '8F0787', { nowMs: 42 })
    assert.equal(plan.kind, 'READY')
    assert.equal(plan.isNaturalFactoryPair, true)
    assert.deepEqual(plan.tags.map(t => t.dump.uidHex), ['AACCEE00', 'AACCEE01'])
    const [record] = await ledger.listSpools()
    assert.equal(record.spool.protocolId, 'AMS_COMPATIBLE')
    assert.equal(record.spool.createdAt, 42)
    assert.equal(record.allocations[0].state, 'RESERVED')
    record.spool.status = 'EMPTY'
    assert.equal((await ledger.listSpools())[0].spool.status, 'ACTIVE')
    assert.ok(await alloc.markTagWritten(plan.spoolId, 1, 50))
    assert.ok(await alloc.markTagWritten(plan.spoolId, 2, 55))
    assert.equal((await alloc.planAndReserveSpool(v, 2)).kind, 'SCARCE_SINGLE_DUMP')
    assert.ok(await alloc.reclaimWipedCuidUid(' aaccee00 ', 60))
    assert.equal((await alloc.computeCapacity(v)).freeDumps, 1)
    assert.equal(await alloc.reclaimWipedCuidUid('AACCEE00'), false)
    assert.equal(await alloc.markTagWritten(plan.spoolId, 1), false)
    assert.ok(await alloc.reclaimWipedCuidUid('AACCEE01', 70))
    assert.equal((await alloc.computeCapacity(v)).freeDumps, 3)
    const [closed] = await (backend === 'memory' ? ledger : create(ctx)).listSpools()
    assert.equal(closed.spool.status, 'EMPTY')
    assert.equal(closed.spool.emptiedAt, 70)
    assert.deepEqual(closed.allocations.map(t => t.reclaimedAt), [60, 70])
    assert.deepEqual(closed.allocations.map(t => t.writtenAt), [50, 55])
  })

  test(backend + ' enforces UID and tray exclusivity across concurrent reservations and variants', async t => {
    const ctx = {}
    t.after(() => ctx.db?.close())
    const ledger = create(ctx)
    const alloc = new UidAllocator(ledger)
    const other = new UidAllocator(backend === 'memory' ? ledger : create(ctx))
    const v = fixture(pair)
    const results = await Promise.all([alloc.planAndReserveSpool(v, 2), other.planAndReserveSpool(v, 2)])
    assert.deepEqual(results.map(p => p.kind).sort(), ['EXHAUSTED', 'READY'])
    for (const d of [[0, 'AACCEE00', 88, 500], [0, '99999999', 10, 500]]) {
      assert.equal((await alloc.planAndReserveSpool({ ...fixture([d]), id: 'other' }, 1)).kind, 'EXHAUSTED')
    }
    const id = results.find(r => r.kind === 'READY').spoolId
    assert.ok(await alloc.cancelUnwrittenSpool(id))
    assert.deepEqual(await ledger.listSpools(), [])
    const next = await alloc.planAndReserveSpool(v, 2)
    assert.ok(await alloc.markTagWritten(next.spoolId, 1))
    assert.ok(await alloc.cancelUnwrittenSpool(next.spoolId))
    assert.equal((await ledger.listSpools())[0].allocations.length, 1)
    assert.equal((await alloc.computeCapacity(v)).freeDumps, 0)
    assert.ok(await alloc.markSpoolEmptyAndReclaim(next.spoolId))
    assert.equal((await alloc.computeCapacity(v)).freeDumps, 2)
  })
}

test('Single tags preserve pairs, scarce mirroring requires both flags, and failures release reservations', async () => {
  const ledger = new InMemorySpoolLedger()
  const alloc = new UidAllocator(ledger)
  const single = await alloc.planAndReserveSpool(fixture([...pair, lone]), 1, '878787', { protocolId: 'ALT' })
  assert.equal(single.tags[0].dump.trayGroupId, 20)
  assert.equal(single.isSampleWeightFallback, true)
  assert.equal((await ledger.listSpools())[0].spool.protocolId, 'ALT')
  const v = fixture([[0, 'AACCEE02', 20, 250]])
  assert.equal((await alloc.planAndReserveSpool(v, 1)).kind, 'EXHAUSTED')
  assert.ok(await alloc.markTagFailed(single.spoolId, 1))
  const scarce = await alloc.planAndReserveSpool(v, 2, '878787', { forceMirrorOnSingleDump: true })
  assert.equal(scarce.kind, 'SCARCE_SINGLE_DUMP')
  assert.equal(scarce.canMirrorSameSpool, false)
  const mirror = await alloc.planAndReserveSpool(v, 2, '878787',
    { allowSameSpoolMirror: true, forceMirrorOnSingleDump: true })
  assert.ok(mirror.tags.every(t => t.isMirroredSameUid))
  assert.ok(await alloc.reclaimWipedCuidUid('AACCEE02'))
  assert.equal((await alloc.computeCapacity(v)).freeDumps, 1)
})

test('Disjoint groups prefer weight, then unused UIDs, then oldest reclaim', async () => {
  const v = fixture([[0, '00000000', 1, 500], [1, '00000001', 2, 1000], [2, '00000002', 3, 1000]])
  const alloc = new UidAllocator(new InMemorySpoolLedger())
  const first = await alloc.planAndReserveSpool(v, 1)
  assert.equal(first.tags[0].dump.dumpIndex, 1)
  await alloc.markTagWritten(first.spoolId, 1)
  await alloc.markSpoolEmptyAndReclaim(first.spoolId, 10)
  const second = await alloc.planAndReserveSpool(v, 1)
  assert.equal(second.tags[0].dump.dumpIndex, 2)
  await alloc.markTagWritten(second.spoolId, 1)
  await alloc.markSpoolEmptyAndReclaim(second.spoolId, 20)
  const dual = await alloc.planAndReserveSpool(v, 2)
  assert.equal(dual.isNaturalFactoryPair, false)
  assert.deepEqual(dual.tags.map(t => t.dump.dumpIndex), [1, 2])
})

test('RDB rollback leaves no orphan after second-side insert failure', async t => {
  const ctx = {}
  t.after(() => ctx.db.close())
  const ledger = new HarmonyRdbSpoolLedger(ctx)
  await ledger.listSpools()
  ctx.db.exec("CREATE TRIGGER fail_second BEFORE INSERT ON tag_allocations WHEN NEW.side = 2 " +
    "BEGIN SELECT RAISE(ABORT, 'injected failure'); END")
  const alloc = new UidAllocator(ledger)
  await assert.rejects(alloc.planAndReserveSpool(fixture(pair), 2), /injected failure/)
  assert.equal(ctx.db.prepare('SELECT COUNT(*) AS n FROM spool_records').get().n, 0)
  assert.deepEqual(await ledger.listSpools(), [])
  ctx.db.exec('DROP TRIGGER fail_second')
  assert.equal((await alloc.planAndReserveSpool(fixture(pair), 2)).kind, 'READY')
})

test('SQLite reopening keeps uncertain sides allocated while releasing only the untouched side', async t => {
  const ctx = {}
  t.after(() => ctx.db.close())
  const repo = new HarmonyRdbSpoolLedger(ctx)
  const allocator = new UidAllocator(repo)
  const v = fixture(pair)
  const plan = await allocator.planAndReserveSpool(v, 2)
  assert.ok(await allocator.markProgress(plan.spoolId, 1, 'IN_FLIGHT'))
  assert.ok(await allocator.cancelUnwrittenSpool(plan.spoolId))
  const reopened = new HarmonyRdbSpoolLedger(ctx)
  const [row] = await reopened.listSpools()
  assert.deepEqual(row.allocations.map(a => a.state), ['IN_FLIGHT'])
  assert.equal(await reopened.markTagFailed(plan.spoolId, 1), false)
  assert.equal(await reopened.markSpoolEmptyAndReclaim(plan.spoolId), false)
  assert.equal((await new UidAllocator(reopened).computeCapacity(v)).freeDumps, 0)
})

test('Manual spool migration preserves old rows once in separate preferences', async () => {
  const rows = [JSON.stringify({ spoolId: 'manual-1', material: 'PA6-GF' })]
  const ctx = { stores: new Map([['spool_snaptap_settings', new Map([['manual', rows]])]]) }
  const store = new HarmonyPreferencesSettingsStore(ctx)
  await store.migrateManualRecords(ctx)
  await store.migrateManualRecords(ctx)
  assert.deepEqual(ctx.stores.get('spool_manual_records').get('manual'), rows)
  assert.equal(ctx.values.has('manual'), false)
})

test('F10: Corrupt or schema-invalid write_sessions payload is flagged as corruptSession and preserved verbatim on disk', async t => {
  const badPayloads = [
    '{corrupt',
    '{"sessionId":"partial"}',
    '{"sessionId":"partial","acknowledged":"false"}',
    JSON.stringify({
      sessionId: 's1', operationId: 's1-1', allocationRef: 'wrong-id',
      sideIndex: 1, totalSides: 1, phase: 'Idle', catalogVersion: 'abc', serial: '1',
      params: {
        sourceTab: 0, variantId: 'v1', ecosystemId: 'ams_compatible',
        tagType: 'FUID', cuidAccessMode: 'REUSABLE_8F0787', dualTag: false, spoolWeightG: 1000
      }
    }),
    JSON.stringify({
      sessionId: 's1', operationId: 's1-1', allocationRef: 'WILL_MATCH',
      sideIndex: 1, totalSides: 1, phase: 'NotAPhase', catalogVersion: 'abc', serial: '1',
      params: {
        sourceTab: 0, variantId: 'v1', ecosystemId: 'ams_compatible',
        tagType: 'FUID', cuidAccessMode: 'REUSABLE_8F0787', dualTag: false, spoolWeightG: 1000
      }
    })
  ]
  for (const raw of badPayloads) {
    const ctx = {}
    t.after(() => ctx.db?.close())
    const ledger = new HarmonyRdbSpoolLedger(ctx)
    const alloc = new UidAllocator(ledger)
    const plan = await alloc.planAndReserveSpool(fixture(pair), 1)
    const payload = raw.replace('WILL_MATCH', plan.spoolId)
    ctx.db.prepare('INSERT OR REPLACE INTO write_sessions (spoolId, payload) VALUES (?, ?)').run(plan.spoolId, payload)
    const rows = await ledger.listSpools()
    assert.equal(rows.length, 1, payload)
    assert.equal(rows[0].spool.spoolId, plan.spoolId, payload)
    assert.equal(rows[0].session, undefined, payload)
    assert.equal(rows[0].corruptSession, true, payload)
    // Unrelated edits must NEVER overwrite or delete the raw corrupt session row.
    assert.equal(await ledger.updateNote(plan.spoolId, 'kept'), true, payload)
    const stored = ctx.db.prepare('SELECT payload FROM write_sessions WHERE spoolId = ?').get(plan.spoolId)
    assert.equal(stored.payload, payload, payload)
  }
})

test('HarmonyRdbSpoolLedger and HarmonyPreferencesSettingsStore clear rejected open promises on retry', async t => {
  const ctx = {}
  t.after(() => ctx.db?.close())
  let rdbAttempts = 0
  const realRdb = relationalStore.getRdbStore
  t.mock.method(relationalStore, 'getRdbStore', async (c, cfg) => {
    if (++rdbAttempts === 1) throw new Error('Transient RDB lock')
    return realRdb.call(relationalStore, c, cfg)
  })
  const ledger = new HarmonyRdbSpoolLedger(ctx)
  await assert.rejects(ledger.listSpools(), /Transient RDB lock/)
  assert.deepEqual(await ledger.listSpools(), [])
  assert.equal(rdbAttempts, 2)

  let prefAttempts = 0
  const realPrefs = preferences.getPreferences
  t.mock.method(preferences, 'getPreferences', async (c, opt) => {
    if (++prefAttempts === 1) throw new Error('Transient prefs failure')
    return realPrefs.call(preferences, c, opt)
  })
  const settingsStore = new HarmonyPreferencesSettingsStore(ctx)
  await assert.rejects(settingsStore.getSettings(), /Unable to read settings/)
  assert.deepEqual(await settingsStore.getSettings(), defaultSettings())
  assert.equal(prefAttempts, 2)
})

test('R09: markTagWritten rejects fractional/overflow/invalid timestamps and loadLedger flags tagType mismatch on acknowledged sessions', async t => {
  const ctx = {}
  t.after(() => ctx.db?.close())
  const ledger = new HarmonyRdbSpoolLedger(ctx)
  const alloc = new UidAllocator(ledger)
  const plan = await alloc.planAndReserveSpool(fixture(pair), 1, '8F0787', { tagType: 'CUID' })
  assert.equal(plan.kind, 'READY')
  for (const badTs of [0, -1, 0.5, 1e70, Number.NaN, Number.POSITIVE_INFINITY, 'invalid']) {
    assert.equal(await ledger.markTagWritten(plan.spoolId, 1, badTs), false, String(badTs))
  }
  const stillReserved = (await ledger.listSpools())[0]
  assert.equal(stillReserved.allocations[0].state, 'RESERVED')
  assert.equal(stillReserved.allocations[0].writtenAt, null)

  // Seed an acknowledged write_sessions payload whose params.tagType disagrees with parent spool_details.tagType ('CUID').
  const mismatchedPayload = JSON.stringify({
    sessionId: 's-ack', operationId: 's-ack-1', allocationRef: plan.spoolId, sideIndex: 1, totalSides: 1,
    catalogVersion: 'v1', serial: '1', phase: 'SafetyStopped', acknowledged: true,
    params: {
      sourceTab: 0, variantId: 'PLA/Basic/Black', ecosystemId: 'AMS_COMPATIBLE',
      tagType: 'FUID', cuidAccessMode: 'REUSABLE_8F0787', dualTag: false, spoolWeightG: 1000
    }
  })
  ctx.db.prepare('INSERT OR REPLACE INTO write_sessions (spoolId, payload) VALUES (?, ?)').run(plan.spoolId, mismatchedPayload)
  const loaded = await ledger.listSpools()
  assert.equal(loaded[0].corruptSession, true)
  assert.equal(loaded[0].session, undefined)
  assert.equal(ctx.db.prepare('SELECT payload FROM write_sessions WHERE spoolId = ?').get(plan.spoolId).payload, mismatchedPayload)
})
