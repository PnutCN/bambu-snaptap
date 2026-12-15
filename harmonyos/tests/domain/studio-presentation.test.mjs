// SPDX-License-Identifier: GPL-3.0-or-later
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { capacityPresentation, inventorySummary, weightPresentation, statusOwner, hardwareStatus,
  filamentNames, filamentColor } from '../../entry/src/main/ets/components/StudioPresentation.ets'
import { PrinterEcosystem as Eco, HardwareState as State } from '../../entry/src/main/ets/components/UiModels.ets'
import { catalog } from './fixtures.mjs'

test('shared capacity pool is never summed or inferred from static dumps', () => {
  const v = catalog.variants.find(v => v.isWritable)
  const cap = (single,dual) => ({maxNewSingleTagSpools:single,maxNewDualTagSpools:dual})
  const project = c => capacityPresentation(v,c,Eco.AMS_COMPATIBLE)
  assert.deepEqual(project(cap(5,2)),{kind:'dual',dual:2,single:5,allocatable:true})
  assert.equal(project(cap(1,0)).kind,'single')
  assert.equal(project(cap(0,0)).kind,'full')
  assert.equal(project(cap(0,0)).allocatable,false)
  assert.equal(project(undefined).kind,'unknown')
  assert.equal(project(cap(-1,2)).kind,'unknown')
  assert.equal(capacityPresentation({...v,isWritable:false},cap(9,3),Eco.AMS_COMPATIBLE).kind,'catalog')
  assert.equal(capacityPresentation(v,cap(9,3),Eco.SNAPMAKER_U1).kind,'readOnly')
  assert.equal(capacityPresentation(v,cap(9,3),Eco.OPEN_PRINT_TAG).kind,'hidden')
})

const spool = {spoolId:'1',status:'ACTIVE',spoolWeightG:1000,tagCount:2,writtenUids:['1234','1234']}
test('unknown, empty, invalid and recorded zero are distinct', () => {
  assert.equal(weightPresentation(spool).kind,'unknown')
  assert.equal(weightPresentation({...spool,status:'EMPTY'}).kind,'empty')
  for (const value of [-1,1001,NaN,Infinity]) {
    assert.deepEqual(weightPresentation({...spool,remainingWeightG:value}),{kind:'invalid'})
  }
  assert.equal(weightPresentation({...spool,remainingWeightG:0,spoolWeightG:0}).kind,'invalid')
  assert.deepEqual(weightPresentation({...spool,remainingWeightG:0}),{kind:'known',remaining:0,percent:0})
  assert.equal(weightPresentation({...spool,remainingWeightG:617}).percent,62)
})

test('inventory deduplicates spools, counts mirrored physical tags, and reports known coverage', () => {
  assert.equal(inventorySummary([]).remaining,undefined)
  assert.equal(inventorySummary([spool]).remaining,undefined)
  assert.deepEqual(inventorySummary([spool,spool,{...spool,spoolId:'manual-1',remainingWeightG:0},
    {...spool,spoolId:'2',remainingWeightG:680,pendingUids:'partial',tagCount:1},
    {...spool,spoolId:'3',remainingWeightG:2000,tagCount:0},{...spool,spoolId:'4',status:'EMPTY'},
    {...spool,spoolId:'5',status:'other'}]),{active:4,tags:3,pending:1,empty:1,known:2,remaining:680})
})

test('only one owner advertises hardware, and Classic is protocol-specific', () => {
  const c = {tab:1,ecosystem:Eco.AMS_COMPATIBLE,hardware:State.NoClassic}
  assert.equal(hardwareStatus(State.NoClassic,Eco.OPEN_PRINT_TAG),State.Ready)
  assert.equal(hardwareStatus(State.NoClassic,Eco.QIDI_BOX),State.NoClassic)
  assert.equal(statusOwner({...c,ecosystem:Eco.ANYCUBIC_ACE}),'none')
  for (const hardware of [State.Disabled,State.NoHardware,State.Unknown,State.NoClassic]) {
    for (const [tab,owner] of ['hud','header','inspector','header'].entries()) {
      assert.equal(statusOwner({...c,tab,hardware}),owner)
      assert.equal(statusOwner({...c,tab,hardware,activeSession:true}),'resume')
      assert.equal(statusOwner({...c,tab,hardware,activeSession:true,workbench:true}),'workbench')
      assert.equal(statusOwner({...c,tab,hardware,activeSession:true,workbench:true,modal:true}),'modal')
    }
  }
  assert.equal(statusOwner({...c,hardware:State.Ready}),'none')
  assert.equal(statusOwner({...c,hardware:State.Ready,tab:2}),'inspector')
})

test('names fall back in both directions without duplicating a line', () => {
  const v = {nameZh:' 拓竹绿 ',nameEn:'Bambu Green',material:'PLA'}
  assert.deepEqual(filamentNames(v,true),{primary:'拓竹绿',secondary:'Bambu Green'})
  assert.deepEqual(filamentNames(v,false),{primary:'Bambu Green',secondary:'拓竹绿'})
  assert.deepEqual(filamentNames({...v,nameEn:''},false),{primary:'拓竹绿',secondary:''})
  assert.deepEqual(filamentNames({...v,nameZh:'Bambu Green'},true),{primary:'Bambu Green',secondary:''})
})

test('RRGGBBAA transparency is applied once, with a separate six-digit fallback', () => {
  assert.equal(filamentColor('#00112280',128).css,'rgba(0,17,34,' + 128 / 255 + ')')
  assert.equal(filamentColor('00112280',0).argb,'#80001122')
  assert.equal(filamentColor('FFFFFF').translucent,false)
  assert.equal(filamentColor('000000',64).argb,'#40000000')
  assert.equal(filamentColor('ffffff00').translucent,true)
  for (const s of ['#abcd','xyz123','ff00ffgg','123456789']) assert.equal(filamentColor(s),undefined)
})

test('theme and locale tables keep identical keys, Chinese fallback and English copy', () => {
  function table(locale,kind) {
    const file = new URL('../../entry/src/main/resources/' + locale + '/element/' + kind + '.json',import.meta.url)
    return Object.fromEntries(JSON.parse(readFileSync(file))[kind].map(r => [r.name,r.value]))
  }
  const light = table('base','color'), dark = table('dark','color')
  assert.deepEqual(Object.keys(light).sort(),Object.keys(dark).sort())
  assert.deepEqual([light.canvas,dark.canvas,light.brand,dark.brand],['#F3F6F5','#000000','#006A50','#63E4BA'])
  const base = table('base','string'), en = table('en_US','string')
  assert.deepEqual(base,table('zh_CN','string'))
  assert.deepEqual(Object.keys(base).sort(),Object.keys(en).sort())
  for (const row of Object.values(en)) assert.doesNotMatch(row,/\p{Script=Han}/u)
})
