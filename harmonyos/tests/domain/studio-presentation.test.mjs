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

import { adjustedRemaining, allowManagement, availableInCatalog, canSubmitPhase, closestAvailable, confirmationKey,
  formattedGrams, isValidManualSpoolRecord, matchesSpool, parseManualSpoolRows, pendingTags, sectorGridAvailable,
  sectorKind, writeBlock }
  from '../../entry/src/main/ets/components/StudioPresentation.ets'
import { defaults, TagAction, TagChipFamily } from '../../entry/src/main/ets/components/UiModels.ets'
import { WritePhase } from '../../entry/src/main/ets/app/WriteSession.ets'

test('catalog filter and near-color promotion distinguish static data from allocatable stock', () => {
  const v = catalog.variants.find(v => v.isWritable)
  const origin = {...v,id:'source',isWritable:false,closestWritableVariantId:v.id}
  const empty = {maxNewSingleTagSpools:0,maxNewDualTagSpools:0}
  const single = {...empty,maxNewSingleTagSpools:1}
  assert.equal(availableInCatalog(v,new Map()),true)
  assert.equal(availableInCatalog(origin,new Map()),false)
  assert.equal(availableInCatalog(v,new Map([[v.id,empty]])),false)
  assert.equal(availableInCatalog(v,new Map([[v.id,single]])),true)
  assert.equal(closestAvailable(origin,v,single),true)
  for (const [target,cap] of [[v,empty],[v,undefined],[origin,single],[undefined,single],
    [{...v,id:'other'},single],[{...v,isWritable:false},single]]) assert.equal(closestAvailable(origin,target,cap),false)
})

test('write gate honors hardware, U1, legacy media and single-only capacity without blocking held spools', () => {
  const v = catalog.variants.find(v => v.isWritable)
  const cap = {maxNewSingleTagSpools:1,maxNewDualTagSpools:0}
  const gate = (settings={}, hardware=State.Ready, count=2, held=false, capacity=cap) =>
    writeBlock({...defaults(),...settings},hardware,v,capacity,count,held)
  assert.equal(gate(),'single')
  assert.equal(gate({},State.Ready,1),'none')
  assert.equal(gate({},State.Ready,2,true),'none')
  assert.equal(gate({},State.Ready,2,false,{...cap,maxNewSingleTagSpools:0}),'full')
  assert.equal(writeBlock(defaults(),State.Ready,v,undefined,1,false),'capacity')
  assert.equal(gate({selectedEcosystemId:Eco.SNAPMAKER_U1}),'readOnly')
  assert.equal(gate({cuidAccessMode:'FULL_LOCK_07878F'}),'legacy')
  assert.equal(gate({selectedEcosystemId:Eco.OPEN_SPOOL,cuidAccessMode:'FULL_LOCK_07878F'},State.Ready,1),'none')
  assert.equal(gate({selectedEcosystemId:Eco.OPEN_PRINT_TAG,cuidAccessMode:'FULL_LOCK_07878F'},State.NoClassic,1),'none')
  const pcVariant = catalog.variants.find(item => item.material === 'PC')
  const supportPla = catalog.variants.find(item => item.material.startsWith('Support for PLA'))
  const pvaVariant = catalog.variants.find(item => item.material === 'PVA')
  assert.ok(pcVariant && supportPla && pvaVariant)
  assert.equal(writeBlock({...defaults(),selectedEcosystemId:Eco.QIDI_BOX},State.Ready,pcVariant,undefined,1,false),'material')
  assert.equal(writeBlock({...defaults(),selectedEcosystemId:Eco.QIDI_BOX},State.Ready,supportPla,undefined,1,false),'material')
  assert.equal(writeBlock({...defaults(),selectedEcosystemId:Eco.QIDI_BOX},State.Ready,pvaVariant,undefined,1,false),'none')
  assert.equal(writeBlock({...defaults(),selectedEcosystemId:Eco.QIDI_BOX,cuidAccessMode:'FULL_LOCK_07878F'},State.Ready,pvaVariant,undefined,1,false),'none')
  for (const hw of [State.NoHardware,State.NoClassic,State.Disabled,State.Unknown]) {
    assert.equal(gate({},hw,1,true),'hardware')
  }
  assert.equal(gate({selectedEcosystemId:Eco.OPEN_PRINT_TAG},State.NoClassic,1),'none')
})

test('overwrite confirmation binds the complete UID and every session identity, including the target spool', () => {
  const state = {phase:'ConfirmOverwrite',sessionId:'session',operationId:'operation',tapEpoch:1,
    completedSides:0,overwriteUid:'0011AABB'}
  const key = confirmationKey(state,'v','r')
  for (const field of Object.keys(state)) assert.notEqual(confirmationKey({...state,[field]:'other'},'v','r'),key)
  assert.notEqual(confirmationKey(state,'v','other'),key)
  assert.notEqual(confirmationKey(state,'other','r'),key)
  for (const phase of Object.values(WritePhase)) {
    assert.equal(canSubmitPhase(phase,state.overwriteUid),['Idle','AwaitingSideTwo','AwaitingRetapSameTag'].includes(phase))
    assert.equal(canSubmitPhase(phase,state.overwriteUid,'AABB'),false)
    assert.equal(canSubmitPhase(phase,state.overwriteUid,'0011AABB'),phase==='ConfirmOverwrite')
  }
})

test('weight changes preserve full or zero, clamp real readings, and never fabricate extra mass', () => {
  for (const [previous,left,next,want] of [[500,500,900,900],[200,0,300,0],[1000,600,400,400],[500,100,900,100]]) {
    assert.equal(adjustedRemaining(previous,left,next),want)
  }
  assert.equal(formattedGrams(1000),'1 000 g')
})

test('management requires current AMS CUID permission and a real Classic 1K sector projection', () => {
  const tag = {ecosystem:Eco.AMS_COMPATIBLE,techLabel:TagChipFamily.MIFARE_CLASSIC_1K,sectorModes:Array(16).fill('878787'),
    canRestoreCuid:true,canWipeCuid:true,isReadOnlyStockSignature:false}
  const cfg = {...defaults(),tagType:'CUID'}
  assert.equal(sectorGridAvailable(tag),true)
  for (const n of [0,15,17]) assert.equal(sectorGridAvailable({...tag,sectorModes:Array(n)}),false)
  assert.equal(sectorGridAvailable({...tag,techLabel:TagChipFamily.NTAG_21X}),false)
  assert.equal(sectorKind('8f 07 87'),'8F0787')
  for (const k of ['878787','FF0780','LOCKED','07878F']) assert.equal(sectorKind(k),k)
  assert.equal(sectorKind('future'),'UNKNOWN')
  for (const action of [TagAction.Wipe,TagAction.Restore]) {
    assert.equal(allowManagement(tag,cfg,action),true)
    assert.equal(allowManagement(tag,defaults(),action),false)
    assert.equal(allowManagement(tag,{...cfg,selectedEcosystemId:Eco.OPEN_SPOOL},action),false)
    assert.equal(allowManagement({...tag,isReadOnlyStockSignature:true},cfg,action),false)
    assert.equal(allowManagement({...tag,canWipeCuid:false,canRestoreCuid:false},cfg,action),false)
  }
  const fuidRollbackTag = {...tag,canWipeCuid:false,canRestoreCuid:true,needsSector0RollbackRecovery:true}
  assert.equal(allowManagement(fuidRollbackTag,defaults(),TagAction.Restore),true)
  assert.equal(allowManagement(fuidRollbackTag,{...defaults(),cuidAccessMode:'FULL_LOCK_07878F'},TagAction.Restore),true)
  assert.equal(allowManagement(fuidRollbackTag,defaults(),TagAction.Wipe),false)
  assert.equal(allowManagement(fuidRollbackTag,cfg,TagAction.Wipe),false)
  assert.equal(allowManagement(tag,defaults(),TagAction.Backup),true)
})

test('ledger search covers bilingual data, protocol, notes and written UIDs without exposing full pending IDs', () => {
  const v = catalog.variants.find(v=>v.nameZh && v.nameEn && v.filamentCode)
  const r = {...spool,variantId:v.id,note:'Drawer 2',writtenUids:['AABBCCDD']}
  for (const q of [v.id,v.nameZh,v.nameEn,v.filamentCode,'creality','bbcc','DRAWER']) {
    assert.equal(matchesSpool(r,v,'Creality CFS',q),true)
  }
  assert.equal(matchesSpool(r,undefined,'','drawer'),true)
  assert.deepEqual(pendingTags('IN_FLIGHT …AABB, SELF_TEST_PENDING …CCDD, FUTURE …00112233'),
    [{state:'IN_FLIGHT',suffix:'AABB'},{state:'SELF_TEST_PENDING',suffix:'CCDD'},{state:'FUTURE',suffix:''}])
  assert.deepEqual(pendingTags(null), [])
})

test('R10 manual spool loader rejects malformed optional fields verbatim and keeps search/note/empty/reload safe', () => {
  const v = catalog.variants.find(item => item.nameZh && item.nameEn && item.filamentCode)
  const validObj = {
    spoolId: 'manual-100',
    protocolId: Eco.AMS_COMPATIBLE,
    variantId: v.id,
    status: 'ACTIVE',
    accessMode: '',
    createdAt: 1700000000000,
    emptiedAt: null,
    note: 'Shelf A',
    category: '',
    material: v.material,
    colorHex: v.primaryRgbaHex,
    spoolWeightG: 1000,
    tagCount: 0
  }
  const corruptWrittenUids = JSON.stringify({ ...validObj, spoolId: 'manual-bad-uids', writtenUids: 'legacy' })
  const corruptUidElem = JSON.stringify({ ...validObj, spoolId: 'manual-bad-elem', writtenUids: ['AABBCCDD', 42] })
  const corruptNote = JSON.stringify({ ...validObj, spoolId: 'manual-bad-note', note: 123 })
  const corruptRemaining = JSON.stringify({ ...validObj, spoolId: 'manual-bad-rem', remainingWeightG: null })
  const corruptTagCount = JSON.stringify({ ...validObj, spoolId: 'manual-bad-cnt', tagCount: -1 })
  const corruptPendingUids = JSON.stringify({ ...validObj, spoolId: 'manual-bad-pending', pendingUids: 'bad' })
  const corruptEco = JSON.stringify({ ...validObj, spoolId: 'manual-bad-eco', protocolId: 'UNKNOWN_ECO' })
  const duplicateValid = JSON.stringify({ ...validObj, note: 'Duplicate' })
  const rawInput = [
    JSON.stringify(validObj),
    corruptWrittenUids,
    corruptUidElem,
    corruptNote,
    corruptRemaining,
    corruptTagCount,
    corruptPendingUids,
    corruptEco,
    duplicateValid
  ]
  const loaded = parseManualSpoolRows(rawInput, catalog.variants)
  assert.equal(loaded.records.length, 1)
  assert.equal(loaded.records[0].spoolId, 'manual-100')
  assert.equal(loaded.records[0].category, v.category)
  assert.deepEqual(loaded.preservedRaw, [
    corruptWrittenUids,
    corruptUidElem,
    corruptNote,
    corruptRemaining,
    corruptTagCount,
    corruptPendingUids,
    corruptEco,
    duplicateValid
  ])
  assert.equal(isValidManualSpoolRecord(JSON.parse(corruptWrittenUids)), false)
  assert.equal(isValidManualSpoolRecord(JSON.parse(corruptPendingUids)), false)
  // Defense-in-depth: matchesSpool never throws even on unvalidated non-array writtenUids / non-string fields
  assert.doesNotThrow(() => matchesSpool({ ...validObj, writtenUids: 'legacy', note: 123 }, v, 'AMS', 'pla'))
  assert.equal(matchesSpool(loaded.records[0], v, 'AMS', 'shelf a'), true)
  // Simulate edit note -> mark empty -> persist -> reload
  const noted = { ...loaded.records[0], note: 'Updated note' }
  const emptied = { ...noted, status: 'EMPTY', emptiedAt: 1700000100000, remainingWeightG: 0 }
  const serialized = [JSON.stringify(emptied), ...loaded.preservedRaw]
  const reloaded = parseManualSpoolRows(serialized, catalog.variants)
  assert.equal(reloaded.records.length, 1)
  assert.equal(reloaded.records[0].note, 'Updated note')
  assert.equal(reloaded.records[0].status, 'EMPTY')
  assert.equal(reloaded.preservedRaw[0], corruptWrittenUids)
  assert.equal(reloaded.preservedRaw.length, 8)
})
