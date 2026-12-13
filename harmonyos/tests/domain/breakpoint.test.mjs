// SPDX-License-Identifier: GPL-3.0-or-later
import { test } from 'node:test'
import assert from 'node:assert/strict'
import {
  cardListLanes,
  classifyWidthBreakpoint,
  contentMaxWidth,
  pageHorizontalMargin,
  useCenterSheet,
  useInlineToolbar,
  useSideRailTabs,
  useSplitInspectorLayout,
  useSplitSnapLayout
} from '../../entry/src/main/ets/theme/BreakpointSystem.ets'
import { InMemorySpoolLedger } from '../../entry/src/main/ets/domain/SpoolLedgerModels.ets'
import { UidAllocator } from '../../entry/src/main/ets/domain/UidAllocator.ets'
import { catalog } from './fixtures.mjs'

test('Multi-form-factor breakpoints cover xs, straight sm, wide-straight sm, foldable md, and tri-fold/tablet lg', () => {
  // Pura X outer screen (xs)
  assert.equal(classifyWidthBreakpoint(280), 'xs')
  assert.equal(pageHorizontalMargin('xs', 280), 12)
  assert.equal(cardListLanes('xs', 280), 1)
  assert.equal(useSideRailTabs('xs'), false)
  assert.equal(useCenterSheet('xs'), false)

  // Mate 90 Pro straight phone (sm: 365vp)
  assert.equal(classifyWidthBreakpoint(365), 'sm')
  assert.equal(pageHorizontalMargin('sm', 365), 16)
  assert.equal(cardListLanes('sm', 365), 1)
  assert.equal(useSplitSnapLayout('sm', 365, 809), false)
  assert.equal(useInlineToolbar('sm'), false)

  // Pura X View wide-straight phone (sm >= 420vp: 440x744vp)
  assert.equal(classifyWidthBreakpoint(440), 'sm')
  assert.equal(pageHorizontalMargin('sm', 440), 20)
  assert.equal(cardListLanes('sm', 440), 1)
  assert.equal(useSplitSnapLayout('sm', 440, 744), false)

  // Landscape phone (sm width 580 > height 365 -> shift layout for camera)
  assert.equal(useSplitSnapLayout('sm', 580, 365), true)

  // Pura X wide-fold unfolded / Mate X dual-fold unfolded (md: 680vp..740vp)
  assert.equal(classifyWidthBreakpoint(720), 'md')
  assert.equal(pageHorizontalMargin('md', 720), 24)
  assert.equal(cardListLanes('md', 720), 2)
  assert.equal(useSideRailTabs('md'), false)
  assert.equal(useSplitSnapLayout('md', 720, 780), true)
  assert.equal(useSplitInspectorLayout('md'), true)
  assert.equal(useInlineToolbar('md'), true)
  assert.equal(useCenterSheet('md'), true)
  assert.equal(contentMaxWidth('md'), 640)

  // Mate XT tri-fold unfolded / MatePad tablet (lg: 960vp & 1200vp)
  assert.equal(classifyWidthBreakpoint(960), 'lg')
  assert.equal(pageHorizontalMargin('lg', 960), 32)
  assert.equal(cardListLanes('lg', 960), 2)
  assert.equal(cardListLanes('lg', 1200), 3)
  assert.equal(useSideRailTabs('lg'), true)
  assert.equal(useSplitSnapLayout('lg', 960, 740), true)
  assert.equal(useCenterSheet('lg'), true)
  assert.equal(contentMaxWidth('lg'), 680)
})

test('SpoolLedger updateNote and UidAllocator computeAllCapacities work cleanly', async () => {
  const ledger = new InMemorySpoolLedger()
  const allocator = new UidAllocator(ledger)
  const marine = catalog.variants.find(v => v.nameEn === 'Marine Blue' && v.material === 'PLA Matte')
  assert.ok(marine)
  const capsBefore = await allocator.computeAllCapacities(catalog.variants)
  assert.equal(capsBefore.size, catalog.variants.length)
  const beforeCap = capsBefore.get(marine.id)
  assert.ok(beforeCap && beforeCap.maxNewDualTagSpools > 0)

  const plan = await allocator.planAndReserveSpool(marine, 2, '878787')
  assert.equal(plan.kind, 'READY')
  assert.equal(await ledger.updateNote(plan.spoolId, '  AMS Slot 2  '), true)
  const rows = await ledger.listSpools()
  assert.equal(rows[0].spool.note, 'AMS Slot 2')
  assert.equal(await ledger.updateNote(plan.spoolId, '   '), true)
  assert.equal((await ledger.listSpools())[0].spool.note, null)

  const capsAfter = await allocator.computeAllCapacities(catalog.variants)
  assert.equal(capsAfter.get(marine.id).maxNewDualTagSpools, beforeCap.maxNewDualTagSpools - 1)
})
