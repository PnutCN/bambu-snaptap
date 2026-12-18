// SPDX-License-Identifier: GPL-3.0-or-later
import test from 'node:test'
import assert from 'node:assert/strict'
import { bytes } from '../../entry/src/main/ets/nfc/Bytes.ets'
import { FakeNtagTagIo, profile } from './fakes.mjs'
import { HarmonyMifareTagIo } from '../../entry/src/main/ets/nfc/io/HarmonyMifareTagIo.ets'
import { HarmonyNtagTagIo } from '../../entry/src/main/ets/nfc/io/HarmonyNtagTagIo.ets'
import { HarmonyNfcVTagIo } from '../../entry/src/main/ets/nfc/io/HarmonyNfcVTagIo.ets'
import { NfcReaderBridge } from '../../entry/src/main/ets/nfc/io/NfcReaderBridge.ets'
import { PrinterEcosystem as E } from '../../entry/src/main/ets/nfc/PrinterEcosystem.ets'

import { tag } from '@kit.ConnectivityKit'

function businessError(code) {
  return Object.assign(new Error('native failure'), { code })
}

function session(overrides = {}) {
  return {
    connected: false,
    connect() {
      assert.equal(this.connected, false)
      this.connected = true
    },
    resetConnection() {
      this.connected = false
    },
    ...overrides
  }
}

test('Classic SDK adapter maps void auth, 3100204 I/O and 3100201 state errors', async () => {
  const classic = session({
    getSectorCount() {
      return 16
    },
    async authenticateSector(s, k, a) {
      assert.deepEqual(k, [1, 2, 3, 4, 5, 6])
      if (s === 1) throw businessError(3100204)
      if (!a) throw businessError(3100201)
    },
    async readSingleBlock() {
      throw businessError(3100204)
    },
    async writeSingleBlock(i, b) {
      assert.equal(i, 4)
      assert.equal(b.length, 16)
      assert.ok(Array.isArray(b))
    }
  })
  const io = new HarmonyMifareTagIo({ uid: [1, 2, 3, 4], technology: [8], classic })
  await io.connect()
  assert.equal(io.getSectorCount(), 16)
  const key = bytes('010203040506')
  assert.equal(await io.authenticateSector(0, key, true), true)
  assert.equal(await io.authenticateSector(1, key, true), false)
  await assert.rejects(io.authenticateSector(0, key, false), /3100201/)
  await assert.rejects(io.readSingleBlock(0), /3100204/)
  await io.writeSingleBlock(4, new Uint8Array(16))
  await io.close()
  assert.equal(classic.connected, false)
})

test('GET_VERSION switches sessions without overlapping Ultralight and NFC-A', async () => {
  const ultra = session({
    async readMultiplePages(p) {
      assert.equal(p, 3)
      return Array(16).fill(0)
    },
    async writeSinglePage(p, b) {
      assert.equal(p, 5)
      assert.deepEqual(b, [1, 2, 3, 4])
    }
  })
  const a = session({
    async transmit(cmd) {
      assert.equal(ultra.connected, false)
      assert.deepEqual(cmd, [96])
      return [0, 4, 4, 2, 1, 0, 17, 3]
    }
  })
  const io = new HarmonyNtagTagIo({
    uid: [4, 1, 2, 3, 4, 5, 6],
    technology: [tag.NFC_A, tag.MIFARE_ULTRALIGHT],
    ultra,
    a
  })
  await io.connect()
  assert.equal(await io.detectChipType(), 504)
  assert.equal(ultra.connected, true)
  assert.equal(a.connected, false)
  await io.writeSinglePage(5, bytes('01020304'))
  await io.close()
})

test('NFC-A only routes Type 2 READ and WRITE and rejects nonzero SAK', async () => {
  const a = session({
    getSak() {
      return 0
    },
    async transmit(data) {
      if (data[0] === 48) {
        assert.deepEqual(data, [48, 3])
        return [225, 16, 18, 0, ...Array(12).fill(0)]
      }
      assert.deepEqual(data, [162, 4, 1, 2, 3, 4])
      return [10]
    }
  })
  const info = { uid: [4, 1, 2, 3, 4, 5, 6], technology: [1], a }
  const io = new HarmonyNtagTagIo(info)
  await io.connect()
  assert.equal(await io.detectChipType(), 144)
  await io.writeSinglePage(4, bytes('01020304'))
  await io.close()
  a.getSak = () => 8
  assert.throws(() => new HarmonyNtagTagIo(info), /Type 2/)
})

test('ISO 15693 addressed GetSystemInfo handles optional fields, READ and WRITE frames', async () => {
  const uid = [1, 2, 3, 4, 5, 6, 7, 224],
    log = []
  const v = session({
    async transmit(b) {
      log.push(b)
      switch (b[1]) {
        case 43:
          return [0, 7, ...uid, 1, 2, 79, 3]
        case 32:
          return [0, 9, 8, 7, 6]
        case 33:
          return [0]
      }
    }
  })
  const io = new HarmonyNfcVTagIo({ uid, v })
  await io.connect()
  assert.equal((await io.getSystemInfo()).capacity, 320)
  assert.deepEqual(await io.readSingleBlock(2), bytes('09080706'))
  await io.writeSingleBlock(3, bytes('04030201'))
  assert.deepEqual(log, [
    [34, 43, ...uid],
    [34, 32, ...uid, 2],
    [34, 33, ...uid, 3, 4, 3, 2, 1]
  ])
  await assert.rejects(io.writeSingleBlock(80, new Uint8Array(4)))
  await io.close()
})

test('NFC-V refuses unexpected UID and negotiates CC geometry on older chips', async () => {
  const uid = [1, 2, 3, 4, 5, 6, 7, 224]
  const v = session({
    async transmit() {
      return [0, 4, ...uid.toReversed(), 79, 3]
    }
  })
  const io = new HarmonyNfcVTagIo({ uid, v })
  await io.connect()
  await assert.rejects(io.getSystemInfo(), /UID/)
  v.transmit = async (b) => (b[1] === 43 ? [1, 1] : [0, 225, 64, 39, 0])
  assert.equal((await io.getSystemInfo()).capacity, 316)
  await io.close()
})

test('Foreground bridge drops concurrent taps and releases busy on failure', async () => {
  const bridge = new NfcReaderBridge(),
    fake = new FakeNtagTagIo()
  const ultra = session({
    async readMultiplePages(i) {
      return Array.from(fake.memory.slice(i * 4, i * 4 + 16))
    },
    async writeSinglePage(i, b) {
      fake.memory.set(b, i * 4)
    }
  })
  const info = { uid: Array.from(fake.uid), technology: [tag.MIFARE_ULTRALIGHT], ultra }
  const config = { ecosystem: E.ANYCUBIC_ACE, variant: profile }
  const first = bridge.dispatch(info, E.ANYCUBIC_ACE, config)
  assert.equal(await bridge.dispatch(info, E.ANYCUBIC_ACE, config), undefined)
  assert.equal((await first).status, 'Success')
  assert.equal((await bridge.dispatch(info, E.ANYCUBIC_ACE)).spoolWeightG, 750)
  assert.equal((await bridge.dispatch(info, E.OPEN_SPOOL, config)).status, 'Error')
  const read = ultra.readMultiplePages
  ultra.readMultiplePages = async () => {
    throw businessError(3100204)
  }
  await assert.rejects(bridge.dispatch(info, E.ANYCUBIC_ACE), /3100204/)
  ultra.readMultiplePages = read
  assert.equal((await bridge.dispatch(info, E.ANYCUBIC_ACE)).materialType, 'PLA Silk')
  assert.equal(ultra.connected, false)
})

test('Foreground bridge does not treat a Classic tag as NTAG', async () => {
  const bridge = new NfcReaderBridge(),
    info = { uid: [1, 2, 3, 4], technology: [tag.NFC_A, tag.MIFARE_CLASSIC] }
  assert.equal(
    (await bridge.dispatch(info, E.OPEN_SPOOL, { ecosystem: E.OPEN_SPOOL, variant: profile })).status,
    'UnsupportedChipForProtocol'
  )
})

test('NFC-V fallback to an unaddressed read never permits an unaddressed write', async () => {
  const uid = [1, 2, 3, 4, 5, 6, 7, 224]
  const frames = []
  const v = session({
    async transmit(frame) {
      frames.push(frame)
      if (frame[0] & 32) return [1, 1]
      if (frame[1] === 43) return [0, 4, ...uid, 79, 3]
      return [0, 0, 0, 0, 0]
    }
  })
  const io = new HarmonyNfcVTagIo({ uid, v })
  await io.connect()
  assert.deepEqual(await io.readSingleBlock(1), new Uint8Array(4))
  await assert.rejects(io.writeSingleBlock(1, new Uint8Array(4)), /Addressed read required/)
  assert.ok(frames.every(frame => frame[1] !== 0x21))
  await io.close()
})

test('HarmonySession sets 1000ms RF timeout after connect and tolerates unsupported setTimeout', async () => {
  const timeouts = []
  const classic = session({
    setTimeout(ms) { timeouts.push(ms) },
    getSectorCount() { return 16 }
  })
  const io = new HarmonyMifareTagIo({ uid: [1, 2, 3, 4], technology: [tag.MIFARE_CLASSIC], classic })
  await io.connect()
  assert.deepEqual(timeouts, [1000])
  await io.close()

  const throwing = session({
    setTimeout() { throw businessError(801) },
    getSectorCount() { return 16 }
  })
  const io2 = new HarmonyMifareTagIo({ uid: [1, 2, 3, 4], technology: [tag.MIFARE_CLASSIC], classic: throwing })
  await io2.connect()
  assert.equal(throwing.connected, true)
  await io2.close()
})

test('Foreground bridge propagates isCurrent guard into inspect and clears busy on mid-read abort', async () => {
  const bridge = new NfcReaderBridge(),
    fake = new FakeNtagTagIo()
  let active = true
  let releaseRead
  const readStarted = new Promise(resolve => { releaseRead = resolve })
  let gateResolve
  const gate = new Promise(resolve => { gateResolve = resolve })
  let firstRead = false
  const ultra = session({
    async readMultiplePages(i) {
      if (firstRead) {
        firstRead = false
        releaseRead()
        await gate
      }
      return Array.from(fake.memory.slice(i * 4, i * 4 + 16))
    },
    async writeSinglePage(i, b) {
      fake.memory.set(b, i * 4)
    }
  })
  const info = { uid: Array.from(fake.uid), technology: [tag.MIFARE_ULTRALIGHT], ultra }
  await bridge.dispatch(info, E.ANYCUBIC_ACE, { ecosystem: E.ANYCUBIC_ACE, variant: profile })
  firstRead = true
  const inFlight = bridge.dispatch(info, E.ANYCUBIC_ACE, undefined, () => active)
  await readStarted
  active = false
  gateResolve()
  await assert.rejects(inFlight, /Cancelled/)
  assert.equal(ultra.connected, false)
  // Bridge must not remain stuck busy after cancellation.
  const next = await bridge.dispatch(info, E.ANYCUBIC_ACE)
  assert.equal(next.materialType, 'PLA Silk')
})

test('F07: dispatchChecked distinguishes busy rejection from wrong-chip undefined', async () => {
  const bridge = new NfcReaderBridge(),
    fake = new FakeNtagTagIo()
  let readStartedResolve
  const readStarted = new Promise(resolve => { readStartedResolve = resolve })
  let gateResolve
  const gate = new Promise(resolve => { gateResolve = resolve })
  let blockFirst = false
  const ultra = session({
    async readMultiplePages(i) {
      if (blockFirst) {
        blockFirst = false
        readStartedResolve()
        await gate
      }
      return Array.from(fake.memory.slice(i * 4, i * 4 + 16))
    },
    async writeSinglePage(i, b) {
      fake.memory.set(b, i * 4)
    }
  })
  const info = { uid: Array.from(fake.uid), technology: [tag.MIFARE_ULTRALIGHT], ultra }
  await bridge.dispatch(info, E.ANYCUBIC_ACE, { ecosystem: E.ANYCUBIC_ACE, variant: profile })
  blockFirst = true
  const inFlight = bridge.dispatchChecked(info, E.ANYCUBIC_ACE)
  await readStarted
  assert.equal(bridge.isBusy(), true)
  const concurrent = await bridge.dispatchChecked(info, E.ANYCUBIC_ACE)
  assert.equal(concurrent.busy, true)
  assert.equal(concurrent.result, undefined)
  gateResolve()
  const finished = await inFlight
  assert.equal(finished.busy, false)
  assert.equal(finished.result.materialType, 'PLA Silk')
  assert.equal(bridge.isBusy(), false)
  // Wrong chip when idle reports busy: false, result: undefined (not busy: true).
  const wrongChip = await bridge.dispatchChecked({ uid: [1, 2, 3, 4], technology: [tag.MIFARE_CLASSIC] }, E.ANYCUBIC_ACE)
  assert.equal(wrongChip.busy, false)
  assert.equal(wrongChip.result, undefined)
})
