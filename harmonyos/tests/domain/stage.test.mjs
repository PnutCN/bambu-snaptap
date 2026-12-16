// SPDX-License-Identifier: GPL-3.0-or-later
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { UiServices } from '../../entry/src/main/ets/components/UiModels.ets'
import { WindowLayoutState } from '../../entry/src/main/ets/theme/WindowLayoutStore.ets'
import { resolveHoverLayout, resolveModalHost } from '../../entry/src/main/ets/theme/BreakpointSystem.ets'
import { tag, nfcController, display, deviceInfo } from './stage-kits.mjs'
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
    resumeForeground() {}, pauseForBackground() {}, unbind() {} }
  ability.onForeground()
  assert.equal(registrations.length, 0)
  ability.onForeground()
  ability.onForeground()
  assert.equal(registrations.length, 0)
  const token = { owner: 'inspect', tapEpoch: 1 }
  ability.startReader(token)
  assert.equal(errors.at(-1), 'NFC unavailable')
  stateChange(nfcController.NfcState.STATE_ON)
  ability.startReader(token)
  ability.startReader(token)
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
  ability.startReader(token)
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

function stage(t, sdk, density = 2) {
  const ability = new EntryAbility()
  const prior = deviceInfo.sdkApiVersion
  deviceInfo.sdkApiVersion = sdk
  const listeners = new Map()
  const frames = []
  const rect = {left:40,top:80,width:440*density,height:707*density}
  const screen = {id:7,rotation:0,width:1000,height:1600}
  const physical = {displayId:7,creaseRects:[]}
  const live = {displayId:7,creaseRects:[]}
  const posture = { status:3 }
  const add = (event, cb) => {
    assert.equal(listeners.has(event),false)
    listeners.set(event,cb)
  }
  const remove = (event, cb) => {
    assert.equal(listeners.get(event),cb)
    listeners.delete(event)
  }
  const ui = {px2vp: px => px/density, getWindowWidthBreakpoint: () => 2, getWindowHeightBreakpoint: () => 0}
  const win = {
    getUIContext: () => ui,
    getWindowProperties: () => ({displayId:7,windowRect:{...rect}}),
    getWindowAvoidArea: type => ({topRect:{height:0},bottomRect:{height:type===4?36*density:0},
      leftRect:{width:0},rightRect:{width:0}}),
    async setPreferredOrientation(value) { this.orientation = value },
    async setWindowLayoutFullScreen() {}, async setWindowSystemBarProperties() {}, on:add,off:remove
  }
  screen.getLiveCreaseRegion = () => live
  t.mock.method(display,'getDisplayByIdSync', () => screen)
  t.mock.method(display,'getCurrentFoldCreaseRegion', () => physical)
  t.mock.method(display,'isFoldable', () => true)
  t.mock.method(display,'getFoldStatus', () => posture.status)
  t.mock.method(display,'on',add)
  t.mock.method(display,'off',remove)
  UiServices.onWindowLayoutChanged = frame => frames.push(frame)
  ability.attachWindowMetrics({getMainWindowSync: () => win})
  assert.equal(win.orientation,5)
  t.after(() => {
    ability.onWindowStageDestroy()
    assert.equal(listeners.size,0)
    deviceInfo.sdkApiVersion = prior
    UiServices.onWindowLayoutChanged = undefined
  })
  return {ability,ui,screen,physical,live,rect,listeners,frames,posture}
}

for (const density of [1.5,3,3.5]) test('floating vp at density ' + density + ', unavailable frames and stale snapshots', t => {
  const {ability,ui,rect,frames} = stage(t,12,density)
  rect.width = 599.9*density
  ability.refreshMainWindowMetrics()
  const stable = frames.at(-1)
  assert.ok(Math.abs(stable.winWidthVp-599.9)<1e-6)
  assert.equal(stable.widthBp,'sm')
  assert.equal(stable.heightBp,'md')
  assert.equal(stable.safeBottomVp,36)
  rect.width = 0
  ability.refreshMainWindowMetrics()
  rect.width = 610*density
  ui.px2vp = () => { throw Error('unattached') }
  ability.refreshMainWindowMetrics()
  assert.equal(frames.at(-1),stable)
  const store = new WindowLayoutState()
  store.apply(stable)
  store.apply(frames[0])
  assert.equal(store.metrics,stable)
})

test('API 13 system breakpoints, moved window, coalesced events, listener cleanup and foreground', async t => {
  const {ability,frames,listeners,rect,physical} = stage(t,13)
  const initial = frames[0]
  assert.deepEqual([initial.widthBp,initial.heightBp],['md','sm'])
  assert.equal(listeners.size,6)
  physical.creaseRects = [{left:0,top:680,width:1000,height:40}]
  for (const event of ['change','windowSizeChange','windowRectChange','avoidAreaChange','foldStatusChange','foldDisplayModeChange']) {
    listeners.get(event)()
  }
  await new Promise(resolve => setTimeout(resolve,5))
  assert.equal(frames.length,2)
  assert.equal(frames[1].foldCreaseBottomVp,350)
  assert.equal(initial.foldCreaseBottomVp,0)
  rect.top += 40
  ability.onConfigurationUpdate({})
  assert.equal(frames.at(-1).foldCreaseBottomVp,330)
  ability.onForeground()
  assert.equal(frames.length,4)
  const stale = listeners.get('windowRectChange')
  ability.onWindowStageDestroy()
  stale()
  await new Promise(resolve => setTimeout(resolve,5))
  assert.equal(frames.length,4)
  assert.equal(listeners.size,0)
})

for (const sdk of [12,14,20,26]) test('API ' + sdk + ' four rotations, live vs physical, XT2 and open modal handoff', t => {
  const {ability,frames,screen,physical,live,posture} = stage(t,sdk)
  const raw = {left:0,top:680,width:1000,height:40}
  assert.equal(resolveModalHost(frames[0]),'bottom')
  for (const [rotation,rect] of [[0,raw],[1,{left:680,top:0,width:40,height:1000}],
    [2,{...raw,top:880}],[3,{left:880,top:0,width:40,height:1000}]]) {
    screen.rotation = rotation
    physical.creaseRects = [rect]
    live.creaseRects = [raw]
    ability.refreshMainWindowMetrics()
    const m = frames.at(-1)
    assert.equal(m.displayRotationDeg,rotation*90)
    assert.equal(m.geometry.live,sdk>=20)
    assert.equal(resolveModalHost(m),'hoverLower')
    assert.equal(resolveHoverLayout(m,{left:6,top:22,width:420,height:500}).lowerStart,328)
  }
  for (const status of [13,21,22,23,1]) {
    posture.status = status
    ability.refreshMainWindowMetrics()
    assert.equal(resolveModalHost(frames.at(-1)),'bottom')
  }
})

test('tag.off invalidates its epoch immediately and retries before a new registration', t => {
  const ability = new EntryAbility()
  const seen = [], callbacks = [], failures = []
  let stuck = true
  t.mock.method(tag,'on',(_mode,_el,_tech,cb) => callbacks.push(cb))
  t.mock.method(tag,'off',() => { if (stuck) throw Error('off') })
  ability.runtime = {onTagDiscovered: info => seen.push(info), readerUnavailable: reason => failures.push(reason),
    resumeForeground() {}, pauseForBackground() {}, unbind() {}}
  ability.onCreate({})
  ability.onForeground()
  const old = {owner:'inspect',tapEpoch:1}
  const current = {owner:'write',tapEpoch:2}
  ability.startReader(old)
  ability.stopReader(old)
  callbacks[0](null,1)
  ability.startReader(current)
  assert.equal(callbacks.length,1)
  assert.equal(failures.at(-1),'Reader cleanup pending')
  stuck = false
  ability.startReader(current)
  ability.stopReader(old)
  callbacks[0](null,2)
  callbacks[1](null,3)
  assert.deepEqual(seen,[3])
  assert.equal(ability.readerCleanupPending,false)
  ability.onWindowStageDestroy()
})

test('a single visible live hinge on a multi-axis panel does not imply tabletop mode', t => {
  const {ability,frames,physical,live} = stage(t,26)
  const rect = {left:0,top:680,width:1000,height:40}
  physical.creaseRects = [rect,{...rect,top:900}]
  live.creaseRects = [rect]
  ability.refreshMainWindowMetrics()
  assert.equal(resolveModalHost(frames.at(-1)),'bottom')
})

import { CameraPreview } from '../../entry/src/main/ets/vision/CoreVisionOcrService.ets'
import { image, camera } from './stage-kits.mjs'
import { recentBackups, LedgerNotes } from '../../entry/src/main/ets/components/UiModels.ets'

test('camera commits rotation once per orientation and preserves the last accepted geometry on rejection', t => {
  const preview = new CameraPreview()
  const calls = []
  let rotation = 0
  t.mock.method(display,'getDefaultDisplaySync', () => ({rotation}))
  preview.preview = {
    getPreviewRotation(degrees) { calls.push(degrees); return (90 + degrees) % 360 },
    setPreviewRotation(angle,lock) { assert.equal(lock,false); if (angle===270) throw Error('driver rejected') }
  }
  assert.ok(preview.syncPreviewRotation())
  assert.ok(preview.syncPreviewRotation())
  rotation = 1
  assert.ok(preview.syncPreviewRotation())
  rotation = 2
  assert.equal(preview.syncPreviewRotation(),false)
  assert.equal(preview.previewRotation(),180)
  assert.deepEqual(calls,[0,90,180])
})

for (const sdk of [12,14,15,23,26]) test('API '+sdk+' full-frame capture keeps center and avoids double rotation', async t => {
  const preview = new CameraPreview()
  const old = deviceInfo.sdkApiVersion
  deviceInfo.sdkApiVersion = sdk
  t.after(() => { deviceInfo.sdkApiVersion=old; delete image.createPixelMapFromSurface
    delete image.createPixelMapFromSurfaceWithTransformation })
  preview.size = {width:1280,height:720}
  preview.activePreviewRotation = 90
  const angles = []
  const reads = []
  let released = 0
  function map(width,height) {
    return { async getImageInfo() {return {size:{width,height}}},rotateSync(angle){angles.push(angle)},
      async release(){ released++ } }
  }
  image.createPixelMapFromSurfaceWithTransformation = async (_,apply) => {
    assert.equal(apply,true)
    reads.push('transformed')
    return map(1280,720)
  }
  image.createPixelMapFromSurface = async (_,region) => {
    reads.push(region?.size.width ?? 'raw')
    if (region?.size.width===720) return map(720,720)
    return map(1280,720)
  }
  const frame = await preview.captureSurfacePixelMap()
  assert.deepEqual(reads,sdk>=23 ? ['transformed'] : sdk>=15 ? ['raw'] : [720,1280])
  assert.equal(released,sdk<15 ? 1 : 0)
  assert.deepEqual(angles,sdk>=23 ? [] : [90])
  await frame.release()
  if (sdk < 15) {
    preview.legacySize = undefined
    image.createPixelMapFromSurface = async () => map(720,1280)
    await (await preview.captureSurfacePixelMap()).release()
    assert.deepEqual(angles,[90])
  }
})

test('fold lens availability follows the preferred back camera or the outer front-only camera', t => {
  const preview = new CameraPreview()
  preview.lens = 'main'
  let devices = [{cameraId:'main',cameraPosition:1}]
  camera.CameraPosition = {CAMERA_POSITION_BACK:1}
  camera.getCameraManager = () => ({getSupportedCameras:()=>devices})
  t.after(() => { delete camera.CameraPosition; delete camera.getCameraManager })
  assert.equal(preview.lensChanged({}),false)
  devices = [{cameraId:'front',cameraPosition:2}]
  assert.equal(preview.lensChanged({}),true)
  preview.lens = 'front'
  assert.equal(preview.lensChanged({}),false)
  devices.push({cameraId:'main',cameraPosition:1})
  assert.equal(preview.lensChanged({}),true)
})

test('backup summaries expose only ecosystem, suffix, time and local index, newest first', () => {
  const item = createdAt => JSON.stringify({createdAt,profile:{uidHex:'AABB1122',ecosystem:'OPEN_SPOOL'},rawData48:'private'})
  const rows = recentBackups([item(5),'malformed',item(10)])
  assert.deepEqual(rows,[{index:2,time:10,ecosystem:'OPEN_SPOOL',suffix:'1122'},
    {index:0,time:5,ecosystem:'OPEN_SPOOL',suffix:'1122'}])
})

test('ledger notes remain keyed by spool across out-of-order refresh, failure and edits during save', async () => {
  const notes = new LedgerNotes()
  const a = {spoolId:'a',note:'old'}, b = {spoolId:'b'}
  notes.open(a)
  notes.drafts.get('a').text = 'dirty'
  let finish
  const saving = notes.save(a,() => new Promise(resolve => { finish = resolve }))
  notes.open(b)
  notes.open({...a,note:'stale'})
  assert.equal(notes.drafts.get('a').text,'dirty')
  notes.drafts.get('a').text = 'new'
  await notes.save(b,async () => false)
  assert.ok(notes.drafts.get('b').failed)
  finish(true)
  await saving
  assert.equal(notes.drafts.get('a').text,'new')
  await notes.save(a,async () => { throw Error('disk') })
  assert.ok(notes.drafts.get('a').failed)
  await notes.save(a,async (_,note) => note==='new')
  assert.equal(notes.drafts.has('a'),false)
  assert.ok(notes.drafts.has('b'))
})

test('immutable BGRA capture reads the visible OCR viewport once and releases the source on success or failure', async t => {
  const preview = new CameraPreview()
  preview.size = {width:1280,height:720}
  preview.activePreviewRotation = 90
  let released = 0
  const source = {
    async getImageInfo() { return { size:{width:1280,height:720},pixelFormat:image.PixelMapFormat.BGRA_8888 } },
    async readPixels({region,stride,pixels}) {
      assert.deepEqual(region,{x:290,y:0,size:{width:700,height:720}})
      assert.equal(stride,2800)
      assert.equal(pixels.byteLength,2800*720)
    },
    async release() { released++ }
  }
  preview.captureSurfacePixelMap = async () => source
  t.after(() => { delete image.createPixelMap })
  const cropped = {}
  image.createPixelMap = async (_,options) => {
    assert.deepEqual(options.size,{width:700,height:720})
    assert.equal(options.srcPixelFormat,image.PixelMapFormat.BGRA_8888)
    assert.equal(options.pixelFormat,image.PixelMapFormat.RGBA_8888)
    return cropped
  }
  assert.equal(await preview.frame(2240,2178,true),cropped)
  assert.equal(released,1)
  image.createPixelMap = async () => { throw Error('bad frame') }
  await assert.rejects(preview.frame(2240,2178,true),/conversion/)
  assert.equal(released,2)
  assert.equal(await preview.frame(2240,2178,false),source)
  assert.equal(released,2)
})

test('a rotated raw sensor capture on API 15 converts once while an already oriented capture remains untouched', async t => {
  const old = deviceInfo.sdkApiVersion
  deviceInfo.sdkApiVersion = 15
  t.after(() => { deviceInfo.sdkApiVersion=old; delete image.createPixelMapFromSurface })
  const preview = new CameraPreview()
  preview.size = {width:1280,height:720}
  preview.activePreviewRotation = 270
  const rotations = []
  for (const [width,height] of [[1280,720],[720,1280]]) {
    image.createPixelMapFromSurface = async () => ({
      async getImageInfo() { return { size:{width,height} } }, rotateSync(deg) { rotations.push(deg) }, async release() {}
    })
    await (await preview.captureSurfacePixelMap()).release()
  }
  assert.deepEqual(rotations,[270])
})

import { StudioDataSource, LedgerBrowse, CatalogFilters, SettingsRoute } from '../../entry/src/main/ets/components/UiModels.ets'

test('virtualized lists deliver reloads even when only selection or capacity changes', () => {
  const source = new StudioDataSource(), snapshots = []
  const listener = {onDataReloaded: () =>
    snapshots.push(Array.from({length:source.totalCount()}, (_,i) => source.getData(i)))}
  source.registerDataChangeListener(listener)
  source.registerDataChangeListener(listener)
  for (const rows of [['a','b'],['a','b'],['b'],['c'],[]]) source.reload(rows)
  source.unregisterDataChangeListener(listener)
  source.reload(['d'])
  assert.deepEqual(snapshots,[['a','b'],['a','b'],['b'],['c'],[]])
  assert.equal(source.getData(0),'d')
})

test('new manual records open their detail even after browsing empty filtered history', () => {
  const state = Object.assign(new LedgerBrowse(),{query:'PETG',empty:true,selected:'old',
    protocolId:'OPEN_SPOOL',filtering:true,anchor:'old'})
  state.showNew('manual-42')
  assert.deepEqual({...state},{selected:'manual-42',detail:true,query:'',empty:false,protocolId:'',filtering:false,anchor:''})
  const catalog = Object.assign(new CatalogFilters(),{category:'PLA',material:'PLA Basic',available:true,expanded:true})
  catalog.clear()
  assert.deepEqual(catalog,new CatalogFilters())
})

test('return closes an open license text before closing the sheet', () => {
  const route = Object.assign(new SettingsRoute(),{notice:true,license:true,document:2})
  assert.equal(route.back(),true)
  assert.equal(route.document,-1)
  assert.equal(route.notice,true)
  assert.equal(route.back(),true)
  assert.equal(route.notice,false)
  assert.equal(route.back(),false)
})

test('backup shelf keeps five newest valid summaries, retains unknown protocols and rejects malformed headers', () => {
  assert.deepEqual(recentBackups([]),[])
  const make = (createdAt, uidHex='FFAABBCC', ecosystem='FUTURE') =>
    JSON.stringify({createdAt,profile:{uidHex,ecosystem},rawData48:'secret'})
  const items = [make(0),make('bad'),make(12,'…1122'),make(11,'FFAABBCC',3),'null','{}',
    ...[7,3,6,4,8,2,5].map(t=>make(t))]
  const rows = recentBackups(items)
  assert.equal(rows.length,7)
  assert.deepEqual(rows.slice(0,5).map(r=>r.time),[8,7,6,5,4])
  assert.equal(rows[0].ecosystem,'FUTURE')
  assert.doesNotMatch(JSON.stringify(rows),/secret|FFAA|rawData48/)
})
