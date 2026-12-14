// SPDX-License-Identifier: GPL-3.0-or-later
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { tag, nfcController } from './stage-kits.mjs'
import EntryAbility from '../../entry/src/main/ets/entryability/EntryAbility.ets'

const config = name => JSON.parse(readFileSync(new URL('../../' + name, import.meta.url)))

test('Stage product targets API 26 (min 12) and requests only offline NFC, vibrate and in-use camera access', () => {
  const app = config('AppScope/app.json5').app
  assert.equal(app.bundleName, 'com.spoolsnaptap.harmony')
  assert.equal(app.vendor, 'spoolsnaptap')
  assert.equal(app.versionCode, 1000000)
  assert.equal(app.versionName, '1.0.0')
  assert.equal(app.icon, '$media:layered_image')
  assert.equal(app.label, '$string:app_name')
  assert.equal(app.configuration, '$profile:configuration')
  const appConfig = config('AppScope/resources/base/profile/configuration.json').configuration
  assert.equal(appConfig.fontSizeScale, 'followSystem')
  assert.equal(appConfig.fontSizeMaxScale, '1.45')
  const expectedNames = { base: '耗材拍碰', zh_CN: '耗材拍碰', en_US: 'Spool SnapTap' }
  for (const locale of ['base', 'zh_CN', 'en_US']) {
    const { string } = config('AppScope/resources/' + locale + '/element/string.json')
    assert.equal(string.find(s => s.name === 'app_name').value, expectedNames[locale])
  }
  const product = config('build-profile.json5').app.products[0]
  assert.equal(product.compatibleSdkVersion, '5.0.0(12)')
  assert.equal(product.targetSdkVersion, '26.0.1')
  const manifest = config('entry/src/main/module.json5').module
  const entryAbility = manifest.abilities[0]
  assert.equal(entryAbility.description, '$string:ability_desc')
  assert.equal(entryAbility.icon, '$media:layered_image')
  assert.equal(entryAbility.startWindowIcon, '$media:app_icon')
  assert.deepEqual(entryAbility.supportWindowMode, ['fullscreen', 'split', 'floating'])
  assert.deepEqual(manifest.metadata, [
    { name: 'ohos.arkui.UIMaterial.state', value: 'enable' }
  ])
  assert.deepEqual(manifest.requestPermissions, [
    { name: 'ohos.permission.NFC_TAG' },
    { name: 'ohos.permission.VIBRATE' },
    { name: 'ohos.permission.CAMERA', reason: '$string:reason_camera',
      usedScene: { abilities: ['EntryAbility'], when: 'inuse' } }
  ])
})

test('Reader registers only on demand, drops stale events and detaches on destruction', t => {
  const ability = new EntryAbility()
  const registrations = []
  const removals = []
  const storage = new Map()
  const received = []
  globalThis.AppStorage = { setOrCreate: (key, info) => storage.set(key, info) }
  t.after(() => { delete globalThis.AppStorage })
  t.mock.method(tag, 'on', (...args) => registrations.push(args))
  t.mock.method(tag, 'off', (...args) => removals.push(args))
  t.mock.method(nfcController, 'isNfcOpen', () => false, { times: 1 })
  ability.onCreate({})
  let stateChange
  const errors = []
  t.mock.method(nfcController, 'on', (type, cb) => { assert.equal(type, 'nfcStateChange'); stateChange = cb })
  t.mock.method(nfcController, 'off', (type, cb) => { assert.equal(cb, stateChange) })
  ability.runtime = { onTagDiscovered: info => received.push(info), readerUnavailable: reason => errors.push(reason),
    cancel() {}, unbind() {} }
  ability.onForeground()
  assert.equal(registrations.length, 0)
  ability.onForeground()
  ability.onForeground()
  assert.equal(registrations.length, 0)
  ability.startReader()
  assert.equal(errors.at(-1), 'NFC unavailable')
  stateChange(nfcController.NfcState.STATE_ON)
  ability.startReader()
  ability.startReader()
  const element = { bundleName: 'com.spoolsnaptap.harmony', moduleName: 'entry', abilityName: 'EntryAbility' }
  assert.equal(registrations.length, 1)
  assert.deepEqual(registrations[0].slice(0, 3), ['readerMode', element, [tag.NFC_A, tag.NFC_V]])
  const dispatch = registrations[0][3]
  const info = { uid: [1, 2, 3, 4] }
  dispatch({ code: 1 }, info)
  assert.equal(received.length, 0)
  dispatch(null, undefined)
  assert.equal(received.length, 0)
  assert.equal(errors.at(-1), 'Reader dispatch empty')
  dispatch(null, info)
  assert.equal(storage.size, 0)
  stateChange(1)
  assert.equal(errors.at(-1), 'NFC off')
  ability.onBackground()
  ability.onForeground()
  ability.startReader()
  dispatch(null, { uid: [9] })
  assert.deepEqual(received, [info])
  assert.equal(storage.size, 0)
  registrations[1][3](null, info)
  ability.onWindowStageDestroy()
  ability.onBackground()
  registrations[1][3](null, info)
  assert.deepEqual(received, [info, info])
  assert.deepEqual(removals, [['readerMode', element], ['readerMode', element]])
})
