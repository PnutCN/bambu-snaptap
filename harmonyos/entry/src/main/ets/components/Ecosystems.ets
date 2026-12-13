// SPDX-License-Identifier: GPL-3.0-or-later
import { PrinterEcosystem as Eco, TagChipFamily as Chip } from './UiModels'

export interface Protocol {
  id: Eco
  badge: string
  chip: Chip
  name: Resource
  note: Resource
  open: boolean
}

export const protocols: Protocol[] = [
  { id: Eco.AMS_COMPATIBLE, badge: 'AMS', chip: Chip.MIFARE_CLASSIC_1K,
    name: $r('app.string.protocol_ams'), note: $r('app.string.note_ams'), open: false },
  { id: Eco.CREALITY_CFS, badge: 'CFS', chip: Chip.MIFARE_CLASSIC_1K,
    name: $r('app.string.protocol_cfs'), note: $r('app.string.note_cfs'), open: false },
  { id: Eco.ANYCUBIC_ACE, badge: 'ACE', chip: Chip.NTAG_21X,
    name: $r('app.string.protocol_ace'), note: $r('app.string.note_ace'), open: false },
  { id: Eco.QIDI_BOX, badge: 'QIDI', chip: Chip.MIFARE_CLASSIC_1K,
    name: $r('app.string.protocol_qidi'), note: $r('app.string.note_qidi'), open: false },
  { id: Eco.ELEGOO, badge: 'ELEGOO', chip: Chip.NTAG_21X,
    name: $r('app.string.protocol_elegoo'), note: $r('app.string.note_elegoo'), open: false },
  { id: Eco.SNAPMAKER_U1, badge: 'U1', chip: Chip.MIFARE_CLASSIC_1K,
    name: $r('app.string.protocol_u1'), note: $r('app.string.note_u1'), open: false },
  { id: Eco.OPEN_PRINT_TAG, badge: 'OpenPrintTag', chip: Chip.ISO_15693_NFCV,
    name: $r('app.string.protocol_opt'), note: $r('app.string.note_opt'), open: true },
  { id: Eco.OPEN_TAG_3D, badge: 'OpenTag3D', chip: Chip.NTAG_21X,
    name: $r('app.string.protocol_ot3d'), note: $r('app.string.note_ot3d'), open: true },
  { id: Eco.OPEN_SPOOL, badge: 'OpenSpool', chip: Chip.NTAG_21X,
    name: $r('app.string.protocol_spool'), note: $r('app.string.note_spool'), open: true },
  { id: Eco.TIGER_TAG, badge: 'TigerTag', chip: Chip.NTAG_21X,
    name: $r('app.string.protocol_tiger'), note: $r('app.string.note_tiger'), open: true }
]

export function protocol(id: Eco): Protocol {
  return protocols.find((p: Protocol) => p.id === id) ?? protocols[0]
}

export function chipLabel(chip: Chip): string {
  if (chip === Chip.MIFARE_CLASSIC_1K) {
    return 'MIFARE 1K'
  }
  return chip === Chip.NTAG_21X ? 'NTAG21x' : 'ISO 15693'
}

export const materials: string[] = ['', 'PLA', 'PETG', 'ABS', 'ASA', 'TPU', 'PA', 'PC', 'PET', 'PPS', 'Support Material']

export function finishLabel(finish: string): Resource {
  switch (finish) {
    case 'support': return $r('app.string.finish_support')
    case 'matte': return $r('app.string.finish_matte')
    case 'silk': return $r('app.string.finish_silk')
    case 'metal': return $r('app.string.finish_metal')
    case 'sparkle': return $r('app.string.finish_sparkle')
    case 'galaxy': return $r('app.string.finish_galaxy')
    case 'marble': return $r('app.string.finish_marble')
    case 'wood': return $r('app.string.finish_wood')
    case 'glow': return $r('app.string.finish_glow')
    case 'translucent': return $r('app.string.finish_translucent')
    case 'cf': return $r('app.string.finish_cf')
    case 'gf': return $r('app.string.finish_gf')
    case 'aero': return $r('app.string.finish_aero')
    case 'tough': return $r('app.string.finish_tough')
    case 'flexible': return $r('app.string.finish_flexible')
    default: return $r('app.string.finish_basic')
  }
}
