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
      const wiped = await Wipe.wipeToBlank(io)
      assert.equal(wiped.status, 'Success')
      assert.equal(hex(io.uid), '11223344')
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

test('CUID wipe succeeds when post-Block-0 re-auth throws due to instant UID switch', async () => {
  const io = new FakeMifareTagIo()
  await write(io)
  const send = io.writeSingleBlock.bind(io)
  let uidChanged = false
  io.writeSingleBlock = async (i, b) => {
    await send(i, b)
    if (i === 0 && hex(b.slice(0, 4)) === '11223344') uidChanged = true
  }
  const auth = io.authenticateSector.bind(io)
  io.authenticateSector = async (...args) => {
    if (uidChanged) throw new Error('Stale TagInfo UID after Block 0 change')
    return auth(...args)
  }
  const wiped = await Wipe.wipeToBlank(io)
  assert.equal(wiped.status, 'Success')
  assert.equal(wiped.newUidHex, '11223344')
})
