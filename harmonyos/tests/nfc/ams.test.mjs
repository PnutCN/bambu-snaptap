// SPDX-License-Identifier: GPL-3.0-or-later
import test from 'node:test'
import assert from 'node:assert/strict'
import { bytes, hex, view } from '../../entry/src/main/ets/nfc/Bytes.ets'
import { FakeMifareTagIo, dump } from './fakes.mjs'
import {
  AccessBits,
  AccessBitMode as Mode
} from '../../entry/src/main/ets/nfc/protocols/ams/AccessBitMode.ets'
import { BambuTagParser } from '../../entry/src/main/ets/nfc/protocols/ams/BambuTagParser.ets'
import { AmsWriteEngine as Engine } from '../../entry/src/main/ets/nfc/protocols/ams/AmsWriteEngine.ets'
import { CuidWipeEngine as Wipe } from '../../entry/src/main/ets/nfc/protocols/ams/CuidWipeEngine.ets'
import { ProtocolAdapterRegistry, ProtocolTag } from '../../entry/src/main/ets/nfc/MultiProtocolModels.ets'
import { ProtocolAdapterBootstrap } from '../../entry/src/main/ets/nfc/ProtocolAdapterBootstrap.ets'
import { PrinterEcosystem as Eco } from '../../entry/src/main/ets/nfc/PrinterEcosystem.ets'

const write = (io, tagType = 'CUID', accessMode, extra = {}) =>
  Engine.executeWrite(io, { data48: dump(), tagType, accessMode, ...extra })

test('Bambu Data48 decodes mixed byte order and optional fields', () => {
  const b = dump(),
    d = BambuTagParser.decode(b)
  assert.equal(d.uidHex, '0A8BD1F2')
  assert.equal(d.filamentType, 'PLA')
  assert.equal(d.materialId, 'GFA00')
  assert.deepEqual(d.allColorsHex, ['#FF6A13FF', '#AA5544FF'])
  assert.deepEqual(
    [
      d.spoolWeightG,
      d.filamentDiameterMm,
      d.dryingTempC,
      d.dryingTimeH,
      d.bedTempC,
      d.minHotendC,
      d.maxHotendC,
      d.filamentLengthM
    ],
    [750, 1.75, 45, 8, 55, 190, 230, 250]
  )
  assert.equal(AccessBits.validateData48Payload(b), true)
  b.fill(0, 480)
  assert.equal(AccessBits.validateData48Payload(b), false)
  view(b).setFloat32(72, NaN, true)
  assert.equal(BambuTagParser.decode(b).filamentDiameterMm, 0)
})

test('All four access modes and every one-bit complement corruption', () => {
  for (const mode of Object.values(Mode)) {
    const b = bytes(mode),
      d = AccessBits.decode(...b)
    assert.equal(d.knownMode, mode)
    assert.equal(d.keyBAuthAllowed, b[1] === 135)
    for (let i = 0; i < 24; i++) {
      const bad = b.slice()
      bad[i >> 3] ^= 1 << i % 8
      assert.equal(AccessBits.decode(...bad).validChecksum, false)
    }
  }
})

test('Invalid BCC and foreign final sector both abort before first write', async () => {
  const io = new FakeMifareTagIo(),
    bad = dump()
  bad[4] ^= 1
  assert.equal((await write(io, 'FUID', undefined, { data48: bad })).status, 'Error')
  io.blocks[63][0] = 0
  assert.equal((await write(io)).status, 'Error')
  assert.deepEqual(io.writes, [])
})

test('FUID programs UID exactly once, then 1..15 trailers, then block 3', async () => {
  const io = new FakeMifareTagIo('FUID'),
    r = await write(io, 'FUID', Mode.CUID_FULL_LOCK_07878F)
  assert.equal(r.status, 'Success')
  assert.equal(r.selfTest, 'NOT_APPLICABLE')
  assert.equal(r.accessMode, '878787')
  assert.equal(io.writes.length, 64)
  assert.deepEqual(io.writes.slice(45), [1, 2, 0, ...Array.from({ length: 15 }, (_, i) => 7 + 4 * i), 3])
  assert.deepEqual(await Engine.inspect(io), dump())
  assert.equal(io.connected, false)
})
for (const mode of ['8F0787', '07878F', '878787'])
  test('CUID ACL ' + mode + ' and wipe behavior', async () => {
    const io = new FakeMifareTagIo(),
      r = await write(io, 'CUID', mode)
    assert.equal(r.status, 'Success')
    assert.equal(r.selfTest, 'PASSED_AMS_SAFE')
    assert.equal(hex(io.blocks[3].slice(6, 9)), mode)
    if (mode === '07878F') {
      await assert.rejects(Wipe.wipeToBlank(io), /Permanent/)
      assert.equal(io.writes.length, 64)
    } else {
      const oldUid = hex(io.uid)
      const wiped = await Wipe.wipeToBlank(io)
      assert.equal(wiped.status, 'Success')
      assert.match(hex(io.uid), /^[0-9A-F]{8}$/)
      assert.notEqual(hex(io.uid), oldUid)
      assert.notEqual(hex(io.uid), '11223344')
      assert.equal(wiped.newUidHex, hex(io.uid))
      assert.equal(AccessBits.validateBlock0(io.blocks[0]), true)
      for (let i = 1; i < 64; i++)
        assert.equal(hex(io.blocks[i]), i % 4 === 3 ? 'FFFFFFFFFFFFFF078069FFFFFFFFFFFF' : '00'.repeat(16))
    }
  })

test('Leaky CUID warning uses identical bytes only', async () => {
  const io = new FakeMifareTagIo('leaky')
  assert.equal((await write(io)).selfTest, 'FAILED_LEAKY_CUID_WARNING')
  assert.deepEqual(io.blocks[0], dump().slice(0, 16))
})

test('UID change RF interruption resumes FUID without burning again', async () => {
  const io = new FakeMifareTagIo('FUID')
  io.uidTear = true
  const r = await write(io, 'FUID')
  assert.equal(r.status, 'PendingReTapFinish')
  const resumed = await Engine.executeWrite(io, r.updatedSession)
  assert.equal(resumed.status, 'Success')
  assert.equal(resumed.recoveredFromTear, true)
  assert.equal(io.writes.filter((i) => i === 0).length, 1)
})
for (const block of [10, 19, 3])
  test('Resume after tear at block ' + block, async () => {
    const io = new FakeMifareTagIo('FUID')
    io.failAt = block
    const r = await write(io, 'FUID')
    assert.equal(r.status, 'TearInterrupted')
    assert.equal((await Engine.executeWrite(io, r.updatedSession)).status, 'Success')
    assert.equal(io.writes.filter((i) => i === 0).length, 1)
  })

test('Mismatched locked data aborts resume without writes', async () => {
  const io = new FakeMifareTagIo('FUID')
  io.failAt = 19
  const r = await write(io, 'FUID')
  io.blocks[4][0] ^= 1
  const n = io.writes.length
  assert.equal((await Engine.executeWrite(io, r.updatedSession)).status, 'Error')
  assert.equal(n, io.writes.length)
})

test('FUID read-only block rolls back original ACL and GPB before other sectors', async () => {
  const io = new FakeMifareTagIo('FUID')
  await write(io, 'FUID')
  io.blocks[3][9] = 71
  const before = structuredClone(io.blocks)
  const r = await Wipe.wipeToBlank(io)
  assert.equal(r.status, 'ReadOnlyBlock0AbortedSafely')
  assert.equal(r.rollbackSucceeded, true)
  assert.deepEqual(io.blocks, before)
})

test('Recovery after losing RF during rollback restores only sector zero', async () => {
  const io = new FakeMifareTagIo('FUID')
  await write(io, 'FUID')
  const before = structuredClone(io.blocks)
  io.failRestore = true
  assert.equal((await Wipe.wipeToBlank(io)).rollbackSucceeded, false)
  assert.deepEqual(io.blocks.slice(4), before.slice(4))
  io.failRestore = false
  await Wipe.restoreUnlockedRecoveryTag(io)
  assert.deepEqual(io.blocks, before)
})

test('Used CUID needs explicit overwrite confirmation', async () => {
  const io = new FakeMifareTagIo()
  await write(io)
  const d = dump()
  d[16] = 66
  assert.equal((await write(io, 'CUID', undefined, { data48: d })).status, 'RequiresOverwriteConfirmation')
  assert.equal(
    (await write(io, 'CUID', undefined, { data48: d, allowOverwriteUsedCuid: true })).status,
    'Success'
  )
  assert.deepEqual(await Engine.inspect(io), d)
})

test('Read-only blank leaves all keys unchanged', async () => {
  const io = new FakeMifareTagIo('readonly')
  assert.equal((await write(io)).status, 'Error')
  assert.equal(io.writes.length, 47)
  assert.ok(io.writes.every((i) => i % 4 !== 3))
})

test('Silent data loss stops the write before the irreversible FUID operation', async () => {
  const io = new FakeMifareTagIo('FUID')
  io.drop = true
  const r = await write(io, 'FUID')
  assert.equal(r.status, 'TearInterrupted')
  assert.equal(r.updatedSession.resumeUidHex, hex(io.uid))
  assert.match(r.detail, /before UID/)
  assert.ok(!io.writes.includes(0) && !io.writes.includes(3))
})

test('Incompatible Classic radio metadata rejects programming', async () => {
  const io = new FakeMifareTagIo()
  io.sak = 24
  assert.equal((await write(io)).status, 'Error')
  io.sak = 8
  io.atqa = bytes('4400')
  assert.equal((await write(io)).status, 'Error')
  assert.deepEqual(io.writes, [])
})

test('Nonblank factory block 4 on readonly Classic is rejected before any RF write', async () => {
  const io = new FakeMifareTagIo('readonly')
  io.blocks[4][9] = 123
  const before = structuredClone(io.blocks)
  const result = await write(io, 'FUID')
  assert.equal(result.status, 'Error')
  assert.match(result.detail, /Non-blank/)
  assert.deepEqual(io.writes, [])
  assert.deepEqual(io.blocks, before)
})

test('Readback mismatch after trailer locking retains a same-UID FUID recovery session', async () => {
  const io = new FakeMifareTagIo('FUID')
  const read = io.readSingleBlock.bind(io)
  let corrupt = true
  io.readSingleBlock = async i => {
    const data = await read(i)
    if (i === 4 && io.writes.includes(3) && corrupt) {
      data[0] ^= 1
      corrupt = false
    }
    return data
  }
  const result = await write(io, 'FUID')
  assert.equal(result.status, 'TearInterrupted')
  assert.equal(result.updatedSession.resumeUidHex, hex(io.uid))
  assert.equal((await Engine.executeWrite(io, result.updatedSession)).status, 'Success')
  assert.equal(io.writes.filter(i => i === 0).length, 1)
})

test('CUID wipe verifies zeroed blocks before changing UID', async () => {
  const io = new FakeMifareTagIo()
  await write(io)
  const uid = hex(io.uid)
  const send = io.writeSingleBlock.bind(io)
  io.writeSingleBlock = async (i, data) => { if (i !== 4) await send(i, data) }
  await assert.rejects(Wipe.wipeToBlank(io), /Wipe data mismatch/)
  assert.equal(hex(io.uid), uid)
})

test('Read-only Block 0 flags uidUnchangedReadOnlyBlock0 so runtime can reclaim IN_FLIGHT UID', async () => {
  const io = new FakeMifareTagIo('readonly')
  const r = await write(io, 'FUID')
  assert.equal(r.status, 'Error')
  assert.equal(r.uidUnchangedReadOnlyBlock0, true)
})

test('One-tap CUID self-test reconnect failure on changed UID requests retap and finishes cleanly', async () => {
  const io = new FakeMifareTagIo()
  const auth = io.authenticateSector.bind(io)
  let reconnectedDuringSelfTest = false
  const close = io.close.bind(io)
  io.close = async () => {
    if (io.writes.includes(3)) reconnectedDuringSelfTest = true
    return close()
  }
  io.authenticateSector = async (...args) => {
    if (reconnectedDuringSelfTest && args[0] === 0) return false
    return auth(...args)
  }
  const first = await write(io, 'CUID', Mode.CUID_REUSABLE_8F0787)
  assert.equal(first.status, 'PendingReTapFinish')
  assert.ok(first.updatedSession)
  assert.equal(first.updatedSession.resumeUidHex, hex(io.uid))

  // Simulate fresh TagInfo discovery with the new UID
  io.authenticateSector = auth
  io.close = close
  const resumed = await Engine.executeWrite(io, first.updatedSession)
  assert.equal(resumed.status, 'Success')
  assert.equal(resumed.selfTest, 'PASSED_AMS_SAFE')
})

test('Block-0 RF tear with uncertain readback accepts resume on either original or target UID', async () => {
  const io = new FakeMifareTagIo('FUID')
  const originalUid = hex(io.uid)
  const writeBlock = io.writeSingleBlock.bind(io)
  const readBlock = io.readSingleBlock.bind(io)
  let dropBlock0 = true
  io.writeSingleBlock = async (i, data) => {
    if (i === 0 && dropBlock0) {
      dropBlock0 = false
      throw new Error('RF field lost before Block 0 commit')
    }
    return writeBlock(i, data)
  }
  let failFallbackRead = true
  io.readSingleBlock = async i => {
    if (i === 0 && !dropBlock0 && failFallbackRead) {
      failFallbackRead = false
      throw new Error('Card lifted during fallback readback')
    }
    return readBlock(i)
  }
  const torn = await write(io, 'FUID')
  assert.equal(torn.status, 'PendingReTapFinish')
  assert.deepEqual(torn.updatedSession.resumeUidCandidates, [originalUid, torn.uidHex])
  assert.equal(hex(io.uid), originalUid)

  // Resuming with the SAME physical card (still bearing originalUid) must succeed!
  const resumed = await Engine.executeWrite(io, torn.updatedSession)
  assert.equal(resumed.status, 'Success')
  assert.equal(hex(io.uid), torn.uidHex)
})

test('F02: CUID wipe returns WipeVerificationPending when post-Block-0 re-auth throws, and verifyWipedBlank distinguishes Verified / StillOldUid / Mismatch', async () => {
  const io = new FakeMifareTagIo()
  const initial = await write(io)
  assert.equal(initial.status, 'Success')
  const oldUid = initial.uidHex
  const send = io.writeSingleBlock.bind(io)
  let uidChanged = false
  io.writeSingleBlock = async (i, b) => {
    await send(i, b)
    if (i === 0 && hex(b.slice(0, 4)) !== oldUid) uidChanged = true
  }
  const auth = io.authenticateSector.bind(io)
  io.authenticateSector = async (...args) => {
    if (uidChanged) throw new Error('Stale TagInfo UID after Block 0 change')
    return auth(...args)
  }
  const wiped = await Wipe.wipeToBlank(io)
  assert.equal(wiped.status, 'WipeVerificationPending')
  assert.equal(wiped.oldUidHex, oldUid)
  assert.match(wiped.newUidHex, /^[0-9A-F]{8}$/)
  assert.notEqual(wiped.newUidHex, oldUid)
  assert.notEqual(wiped.newUidHex, '11223344')
  assert.ok(wiped.expectedBlock0Hex && wiped.expectedBlock0Hex.startsWith(wiped.newUidHex))

  // Re-enabling auth on the genuinely switched blank card verifies cleanly.
  io.authenticateSector = auth
  assert.equal(await Wipe.verifyWipedBlank(io, wiped.expectedBlock0Hex, oldUid), 'Verified')

  // A card that still reports oldUid must return StillOldUid.
  const staleCard = new FakeMifareTagIo()
  staleCard.blocks[0].set(bytes(oldUid), 0)
  assert.equal(await Wipe.verifyWipedBlank(staleCard, wiped.expectedBlock0Hex, oldUid), 'StillOldUid')

  // A card with non-blank data or wrong header must return Mismatch.
  const wrongCard = new FakeMifareTagIo()
  wrongCard.blocks[0].set(bytes(wiped.expectedBlock0Hex), 0)
  wrongCard.blocks[4][0] = 0xAB
  assert.equal(await Wipe.verifyWipedBlank(wrongCard, wiped.expectedBlock0Hex, oldUid), 'Mismatch')
})

test('F01: CUID confirmed overwrite on FUID distinguishes safe rollback vs ReadOnlyBlock0RollbackFailed', async () => {
  const io = new FakeMifareTagIo('FUID')
  assert.equal((await write(io, 'FUID')).status, 'Success')
  const before = structuredClone(io.blocks)
  const other = dump()
  other[16] = 66
  const safe = await write(io, 'CUID', Mode.CUID_REUSABLE_8F0787, { data48: other, allowOverwriteUsedCuid: true })
  assert.equal(safe.status, 'ReadOnlyBlock0AbortedSafely')
  assert.equal(safe.rollbackSucceeded, true)
  assert.equal(safe.uidUnchangedReadOnlyBlock0, true)
  assert.deepEqual(io.blocks, before)

  // Now simulate RF drop during Sector 0 restore: must NOT report AbortedSafely!
  io.failRestore = true
  const broken = await write(io, 'CUID', Mode.CUID_REUSABLE_8F0787, { data48: other, allowOverwriteUsedCuid: true })
  assert.equal(broken.status, 'ReadOnlyBlock0RollbackFailed')
  assert.equal(broken.rollbackSucceeded, false)
  assert.equal(broken.uidUnchangedReadOnlyBlock0, true)
  assert.equal(broken.originalAccessMode, Mode.BAMBU_ORIGINAL_878787)
  assert.equal(broken.originalGpb, 105)
  assert.equal(AccessBits.mode(io.blocks[3]), Mode.FACTORY_BLANK_FF0780)

  // Explicit Sector 0 recovery restores exact original access bits & GPB.
  io.failRestore = false
  await Wipe.restoreUnlockedRecoveryTag(io, broken.originalAccessMode, broken.originalGpb)
  assert.equal(AccessBits.mode(io.blocks[3]), Mode.BAMBU_ORIGINAL_878787)
  assert.equal(io.blocks[3][9], 105)
})

test('F03: CUID confirmed overwrite tearing mid-unlock, at first/mid/final data block resumes cleanly while rejecting foreign non-blank data', async () => {
  const baseData = dump()
  const targetData = dump()
  targetData[0] = 0xAA
  targetData[1] = 0xBB
  targetData[2] = 0xCC
  targetData[3] = 0xDD
  targetData[4] = 0xAA ^ 0xBB ^ 0xCC ^ 0xDD
  for (let b = 1; b < 48; b++) {
    if (b === 0) continue
    targetData[b * 16] = (b * 7 + 3) & 0xff
  }

  for (const tearPoint of [
    { label: 'mid-unlock sector 5 trailer', block: 5 * 4 + 3 },
    { label: 'first data block 4', block: 4 },
    { label: 'mid data block 20', block: 20 },
    { label: 'final data block 2', block: 2 }
  ]) {
    const io = new FakeMifareTagIo('CUID')
    assert.equal((await write(io, 'CUID', Mode.CUID_REUSABLE_8F0787, { data48: baseData })).status, 'Success')
    const baseUid = hex(io.uid)
    let sourceDigestsSeen
    const send = io.writeSingleBlock.bind(io)
    let tripped = false
    io.writeSingleBlock = async (i, b) => {
      if (!tripped && i === tearPoint.block) {
        tripped = true
        throw new Error('RF tear at ' + tearPoint.label)
      }
      return send(i, b)
    }
    const torn = await write(io, 'CUID', Mode.CUID_REUSABLE_8F0787, {
      data48: targetData,
      allowOverwriteUsedCuid: true,
      beforeWrite: async (digests) => { sourceDigestsSeen = digests }
    })
    assert.equal(torn.status, 'TearInterrupted', tearPoint.label)
    assert.ok(Array.isArray(sourceDigestsSeen) && sourceDigestsSeen.length === 48, tearPoint.label)
    assert.ok(torn.updatedSession?.overwriteSourceBlockDigests?.length === 48, tearPoint.label)
    assert.equal(torn.updatedSession.resumeUidHex, baseUid, tearPoint.label)

    // Resume on same physical card without re-confirming overwrite.
    io.writeSingleBlock = send
    const resumed = await Engine.executeWrite(io, torn.updatedSession)
    assert.equal(resumed.status, 'Success', tearPoint.label)
    assert.equal(resumed.recoveredFromTear, true, tearPoint.label)
    assert.equal(hex(io.uid), 'AABBCCDD', tearPoint.label)
  }

  // Foreign non-blank block on a torn factory card must still be rejected.
  const ioForeign = new FakeMifareTagIo('CUID')
  assert.equal((await write(ioForeign, 'CUID', Mode.CUID_REUSABLE_8F0787, { data48: baseData })).status, 'Success')
  const send = ioForeign.writeSingleBlock.bind(ioForeign)
  let tripped = false
  ioForeign.writeSingleBlock = async (i, b) => {
    if (!tripped && i === 4) {
      tripped = true
      throw new Error('RF tear')
    }
    return send(i, b)
  }
  const torn = await write(ioForeign, 'CUID', Mode.CUID_REUSABLE_8F0787, {
    data48: targetData,
    allowOverwriteUsedCuid: true
  })
  assert.equal(torn.status, 'TearInterrupted')
  ioForeign.writeSingleBlock = send
  // Corrupt block 8 to neither zero, nor baseData, nor targetData.
  ioForeign.blocks[8].fill(0x5A)
  const rejected = await Engine.executeWrite(ioForeign, torn.updatedSession)
  assert.equal(rejected.status, 'Error')
  assert.match(rejected.detail, /Non-blank factory data/)
})

test('F20: AMS inspect returns best-effort 16-sector grid with readableBlocksMask/isPartialRead on damaged tag and rejects blank factory or foreign tags', async () => {
  const registry = ProtocolAdapterBootstrap.registerAll(new ProtocolAdapterRegistry())
  // Blank factory Classic tag must NOT decode as a #00000000 Bambu tag.
  const blankTag = new ProtocolTag()
  blankTag.classic = new FakeMifareTagIo()
  assert.equal(await registry.inspect(Eco.AMS_COMPATIBLE, blankTag), undefined)

  // Completely foreign Classic tag must fail inspect.
  const foreign = new FakeMifareTagIo()
  for (let s = 0; s < 16; s++) foreign.blocks[s * 4 + 3].set(bytes('123456789ABC'), 0)
  await assert.rejects(Engine.inspect(foreign), /Foreign/)

  // Healthy tag has full 48-block mask and isPartialRead === false.
  const healthy = new FakeMifareTagIo('FUID')
  assert.equal((await write(healthy, 'FUID')).status, 'Success')
  const healthyTag = new ProtocolTag()
  healthyTag.classic = healthy
  const healthyInspected = await registry.inspect(Eco.AMS_COMPATIBLE, healthyTag)
  assert.ok(healthyInspected)
  assert.equal(healthyInspected.isPartialRead, false)
  assert.equal(healthyInspected.readableSectorCount, 16)
  assert.equal(healthyInspected.readableBlocksMask, 'FFFFFFFFFFFF')

  // Written Bambu tag with one foreign/damaged sector still returns a full 16-sector grid marking it LOCKED + partial mask.
  const damaged = new FakeMifareTagIo('FUID')
  assert.equal((await write(damaged, 'FUID')).status, 'Success')
  damaged.blocks[5 * 4 + 3].set(bytes('123456789ABC'), 0)
  const modes = []
  const factory = []
  const readableBlocks = []
  const raw = await Engine.inspect(damaged, modes, factory, readableBlocks)
  assert.equal(raw.length, 768)
  assert.equal(modes.length, 16)
  assert.equal(readableBlocks.length, 48)
  assert.equal(readableBlocks[15], false)
  assert.equal(readableBlocks[16], false)
  assert.equal(readableBlocks[17], false)
  assert.equal(readableBlocks[0], true)
  assert.equal(modes[5], undefined)
  assert.equal(modes[0], Mode.BAMBU_ORIGINAL_878787)
  const damagedTag = new ProtocolTag()
  damagedTag.classic = damaged
  const inspected = await registry.inspect(Eco.AMS_COMPATIBLE, damagedTag)
  assert.ok(inspected)
  assert.equal(inspected.amsLocked, true)
  assert.equal(inspected.isPartialRead, true)
  assert.equal(inspected.readableSectorCount, 15)
  assert.notEqual(inspected.readableBlocksMask, 'FFFFFFFFFFFF')
  assert.equal(inspected.sectorModes.length, 16)
  assert.equal(inspected.sectorModes[5], 'LOCKED')
  assert.equal(inspected.sectorModes[0], '878787')
})

test('R13: AMS inspect reads per-block (preserving sibling blocks on single-block failure) and separates ACL parse anomaly from data readability', async () => {
  const registry = ProtocolAdapterBootstrap.registerAll(new ProtocolAdapterRegistry())

  // 1. Single-block failure on block 4 (first), block 5 (mid), and block 6 (last) of sector 1:
  // ONLY that single bit is cleared in readableBlocksMask and sibling blocks in sector 1 are preserved!
  for (const [failBlock, dataIdx, expectedMaskPrefix] of [
    [4, 3, 'F7'], // byte 0 = 0xFF ^ (1 << 3) = 0xF7
    [5, 4, 'EF'], // byte 0 = 0xFF ^ (1 << 4) = 0xEF
    [6, 5, 'DF']  // byte 0 = 0xFF ^ (1 << 5) = 0xDF
  ]) {
    const io = new FakeMifareTagIo('FUID')
    assert.equal((await write(io, 'FUID')).status, 'Success')
    const expectedBlock4 = io.blocks[4].slice()
    const expectedBlock5 = io.blocks[5].slice()
    const expectedBlock6 = io.blocks[6].slice()
    const origRead = io.readSingleBlock.bind(io)
    io.readSingleBlock = async i => {
      if (i === failBlock) throw new Error('RF read error at block ' + failBlock)
      return origRead(i)
    }
    const ptag = new ProtocolTag()
    ptag.classic = io
    const decoded = await registry.inspect(Eco.AMS_COMPATIBLE, ptag)
    assert.ok(decoded, 'failBlock=' + failBlock)
    assert.equal(decoded.readableBlockCount, 47, 'failBlock=' + failBlock)
    assert.equal(decoded.completeSectorCount, 15, 'failBlock=' + failBlock)
    assert.equal(decoded.readableSectorCount, 15, 'failBlock=' + failBlock)
    assert.equal(decoded.isPartialRead, true, 'failBlock=' + failBlock)
    assert.equal(decoded.hasUnknownAcl, false, 'failBlock=' + failBlock)
    assert.ok(decoded.readableBlocksMask.startsWith(expectedMaskPrefix),
      `failBlock=${failBlock} mask=${decoded.readableBlocksMask}`)
    // Verify sibling blocks in sector 1 were preserved verbatim in rawData48 while failed block is zeroed!
    if (failBlock !== 4) assert.deepEqual(decoded.rawData48.slice(48, 64), expectedBlock4)
    if (failBlock !== 5) assert.deepEqual(decoded.rawData48.slice(64, 80), expectedBlock5)
    if (failBlock !== 6) assert.deepEqual(decoded.rawData48.slice(80, 96), expectedBlock6)
    assert.equal(decoded.rawData48.slice(dataIdx * 16, dataIdx * 16 + 16).every(b => b === 0), true)
    // When block 6 fails, blocks 4 & 5 still decode color & spool weight!
    if (failBlock === 6) {
      assert.ok(decoded.colorHexes.length >= 1)
      assert.equal(decoded.bedTempC, undefined)
    }
  }

  // 2. Anomalous trailer ACL checksum on sector 1 while ALL 48 data blocks read cleanly:
  // readableBlocksMask === FFFFFFFFFFFF, readableBlockCount === 48, completeSectorCount === 16,
  // isPartialRead === false, AND hasUnknownAcl === true (aclUnknownSectors === [1], sectorModes[1] === 'UNKNOWN')!
  const aclCard = new FakeMifareTagIo('FUID')
  assert.equal((await write(aclCard, 'FUID')).status, 'Success')
  const expectedSec1 = new Uint8Array(48)
  expectedSec1.set(aclCard.blocks[4], 0)
  expectedSec1.set(aclCard.blocks[5], 16)
  expectedSec1.set(aclCard.blocks[6], 32)
  // Corrupt ONLY the access bits checksum bytes (6..8) of sector 1 trailer while keeping Key A valid!
  aclCard.blocks[7][6] = 0x00
  aclCard.blocks[7][7] = 0x00
  aclCard.blocks[7][8] = 0x00
  const aclTag = new ProtocolTag()
  aclTag.classic = aclCard
  const aclDecoded = await registry.inspect(Eco.AMS_COMPATIBLE, aclTag)
  assert.ok(aclDecoded)
  assert.equal(aclDecoded.readableBlocksMask, 'FFFFFFFFFFFF')
  assert.equal(aclDecoded.readableBlockCount, 48)
  assert.equal(aclDecoded.completeSectorCount, 16)
  assert.equal(aclDecoded.readableSectorCount, 16)
  assert.equal(aclDecoded.isPartialRead, false)
  assert.equal(aclDecoded.hasUnknownAcl, true)
  assert.deepEqual(aclDecoded.aclUnknownSectors, [1])
  assert.equal(aclDecoded.sectorModes[1], 'UNKNOWN')
  assert.equal(aclDecoded.amsLocked, true)
  assert.deepEqual(aclDecoded.rawData48.slice(48, 96), expectedSec1)
  assert.ok(aclDecoded.colorHexes.length >= 1)
})

test('R05: beforeSector0Unlock failure aborts both AmsWriteEngine and CuidWipeEngine with 0 RF writes and untouched 878787 ACL', async () => {
  const io = new FakeMifareTagIo('FUID')
  assert.equal((await write(io, 'FUID')).status, 'Success')
  const beforeBlocks = structuredClone(io.blocks)
  const writesBefore = io.writes.length

  const other = dump()
  other[16] = 77
  let writeIntentSeen = null
  const writeAbort = await write(io, 'CUID', Mode.CUID_REUSABLE_8F0787, {
    data48: other,
    allowOverwriteUsedCuid: true,
    beforeSector0Unlock: async intent => {
      writeIntentSeen = intent
      throw new Error('WAL unavailable')
    }
  })
  assert.equal(writeAbort.status, 'Error')
  assert.equal(writeAbort.uidUnchangedReadOnlyBlock0, true)
  assert.equal(writeIntentSeen?.uidHex, hex(io.uid))
  assert.equal(writeIntentSeen?.originalAccessMode, Mode.BAMBU_ORIGINAL_878787)
  assert.equal(writeIntentSeen?.originalGpb, 105)
  assert.equal(io.writes.length, writesBefore)
  assert.deepEqual(io.blocks, beforeBlocks)
  assert.equal(AccessBits.mode(io.blocks[3]), Mode.BAMBU_ORIGINAL_878787)

  let wipeIntentSeen = null
  const wipeAbort = await Wipe.wipeToBlank(io, {
    beforeSector0Unlock: async intent => {
      wipeIntentSeen = intent
      throw new Error('WAL unavailable on wipe')
    }
  })
  assert.equal(wipeAbort.status, 'Error')
  assert.equal(wipeIntentSeen?.uidHex, hex(io.uid))
  assert.equal(wipeIntentSeen?.originalAccessMode, Mode.BAMBU_ORIGINAL_878787)
  assert.equal(io.writes.length, writesBefore)
  assert.deepEqual(io.blocks, beforeBlocks)
  assert.equal(AccessBits.mode(io.blocks[3]), Mode.BAMBU_ORIGINAL_878787)
})
