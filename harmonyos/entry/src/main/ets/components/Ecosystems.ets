// SPDX-License-Identifier: GPL-3.0-or-later
import { PrinterEcosystem as Eco, TagChipFamily as Chip, ecosystemMetadata } from '../nfc/PrinterEcosystem'

export interface Protocol {
  id: Eco
  badge: string
  chip: Chip
  name: Resource
  note: Resource
  open: boolean
}

function entry(id: Eco, badge: string, name: Resource, note: Resource): Protocol {
  const meta = ecosystemMetadata(id)
  return { id: id, badge: badge, name: name, note: note, chip: meta.chipFamily, open: meta.isOpenStandard }
}

export function capability(id: Eco): Resource {
  const meta = ecosystemMetadata(id)
  if (meta.isReadOnlyOnStockFirmware) return $r('app.string.capacity_read_only')
  if (meta.supportsRemainingWeight) return $r('app.string.eco_remaining')
  if (!meta.supportsFreeWrite) return $r('app.string.eco_migration')
  if (meta.supportsDualTag) return $r('app.string.eco_dual')
  if (id === Eco.QIDI_BOX || id === Eco.OPEN_SPOOL) return $r('app.string.eco_weight_local')
  return $r('app.string.eco_single')
}

export const protocols: Protocol[] = [
  entry(Eco.AMS_COMPATIBLE, 'AMS', $r('app.string.protocol_ams'), $r('app.string.note_ams')),
  entry(Eco.CREALITY_CFS, 'CFS', $r('app.string.protocol_cfs'), $r('app.string.note_cfs')),
  entry(Eco.ANYCUBIC_ACE, 'ACE', $r('app.string.protocol_ace'), $r('app.string.note_ace')),
  entry(Eco.QIDI_BOX, 'QIDI', $r('app.string.protocol_qidi'), $r('app.string.note_qidi')),
  entry(Eco.ELEGOO, 'ELEGOO', $r('app.string.protocol_elegoo'), $r('app.string.note_elegoo')),
  entry(Eco.SNAPMAKER_U1, 'U1', $r('app.string.protocol_u1'), $r('app.string.note_u1')),
  entry(Eco.OPEN_PRINT_TAG, 'OpenPrintTag', $r('app.string.protocol_opt'), $r('app.string.note_opt')),
  entry(Eco.OPEN_TAG_3D, 'OpenTag3D', $r('app.string.protocol_ot3d'), $r('app.string.note_ot3d')),
  entry(Eco.OPEN_SPOOL, 'OpenSpool', $r('app.string.protocol_spool'), $r('app.string.note_spool')),
  entry(Eco.TIGER_TAG, 'TigerTag', $r('app.string.protocol_tiger'), $r('app.string.note_tiger'))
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
