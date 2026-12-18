// SPDX-License-Identifier: GPL-3.0-or-later
import { PrinterEcosystem as E } from '../PrinterEcosystem'
import { hex } from '../Bytes'
import { MultiProtocolWriteOutcome, UnifiedDecodedTag, defaultRegistry } from '../MultiProtocolModels'
import type {
  MultiProtocolWriteConfig,
  ProtocolAdapter,
  ProtocolAdapterRegistry,
  ProtocolTag
} from '../MultiProtocolModels'
import { AccessBitMode as Mode } from './ams/AccessBitMode'
import { AmsWriteEngine, encodeReadableBlocksMask } from './ams/AmsWriteEngine'
import { BambuTagParser } from './ams/BambuTagParser'
import { CrealityCfsTagEngine } from './creality/CrealityCfsTagEngine'
import { CrealityMaterialCatalog } from './creality/CrealityMaterialCatalog'
import { QidiBoxTagEngine } from './qidi/QidiBoxTagEngine'
import { QidiMaterialCatalog } from './qidi/QidiMaterialCatalog'
import { SnapmakerTagDecoder } from './snapmaker/SnapmakerTagDecoder'
import { AnycubicAceTagEngine } from './anycubic/AnycubicAceTagEngine'
import { AnycubicSkuCatalog } from './anycubic/AnycubicSkuCatalog'
import { ElegooTagEngine } from './elegoo/ElegooTagEngine'
import { ElegooMaterialCatalog } from './elegoo/ElegooMaterialCatalog'
import { OpenPrintTagEngine } from './openprinttag/OpenPrintTagEngine'
import { OpenTag3DTagEngine } from './opentag3d/OpenTag3DTagEngine'
import { OpenSpoolTagEngine } from './openspool/OpenSpoolTagEngine'
import { TigerTagEngine } from './tigertag/TigerTagEngine'
import { TigerTagCodec } from './tigertag/TigerTagCodec'

class AmsWriteEngineAdapter implements ProtocolAdapter {
  readonly ecosystem: E = E.AMS_COMPATIBLE
  async inspect(tag: ProtocolTag): Promise<UnifiedDecodedTag | undefined> {
    const io = tag.classic
    if (!io) return undefined
    const r = new UnifiedDecodedTag(this.ecosystem, io.uid)
    const modes: (Mode | undefined)[] = []
    const factory: boolean[] = []
    const readableBlocks: boolean[] = []
    const aclUnknownSectors: number[] = []
    const raw = await AmsWriteEngine.inspect(io, modes, factory, readableBlocks, aclUnknownSectors)
    const allFactory = factory.length === 16 && factory.every((v: boolean) => v)
    const d = BambuTagParser.decode(raw)
    if (allFactory && (raw.subarray(16).every((b: number) => b === 0) ||
      (!d.filamentType && !d.materialId && !d.variantId))) {
      return undefined
    }
    const readableBlockCount = readableBlocks.filter((ok: boolean): boolean => ok).length
    let completeSectorCount = 0
    for (let s = 0; s < 16; s++) {
      if (readableBlocks[s * 3] === true && readableBlocks[s * 3 + 1] === true && readableBlocks[s * 3 + 2] === true) {
        completeSectorCount++
      }
    }
    r.partialWipe = BambuTagParser.partialWipe(factory)
    r.factoryKeys = factory[0]
    r.amsAccessMode = modes[0]
    r.amsLocked = modes.includes(undefined) || modes.includes(Mode.CUID_FULL_LOCK_07878F) ||
      aclUnknownSectors.length > 0 || readableBlockCount < 48
    r.readableBlocksMask = encodeReadableBlocksMask(readableBlocks)
    r.readableBlockCount = readableBlockCount
    r.completeSectorCount = completeSectorCount
    r.readableSectorCount = completeSectorCount
    r.isPartialRead = readableBlockCount < 48
    r.aclUnknownSectors = aclUnknownSectors.length > 0 ? aclUnknownSectors.slice() : undefined
    r.hasUnknownAcl = aclUnknownSectors.length > 0
    r.sectorModes = modes.map((m: Mode | undefined, s: number): string => {
      if (m === Mode.BAMBU_ORIGINAL_878787) return '878787'
      if (m === Mode.CUID_REUSABLE_8F0787) return '8F0787'
      if (m === Mode.FACTORY_BLANK_FF0780) return 'FF0780'
      if (m === Mode.CUID_FULL_LOCK_07878F) return '07878F'
      return aclUnknownSectors.includes(s) ? 'UNKNOWN' : 'LOCKED'
    })
    r.rawData48 = raw
    r.brandName = 'Bambu Lab'
    // Derive each metadata field strictly from the actual readability of its Data48 block(s).
    r.materialType = readableBlocks[2] === true ? d.filamentType : undefined
    r.detailedType = readableBlocks[3] === true ? d.detailedType :
      (readableBlocks[2] === true ? d.filamentType : undefined)
    r.colorHexes = readableBlocks[4] === true ?
      (readableBlocks[12] === true ? d.allColorsHex : [d.primaryColorHex]) : []
    r.spoolWeightG = readableBlocks[4] === true ? d.spoolWeightG : undefined
    r.diameterMm = readableBlocks[4] === true ? d.filamentDiameterMm : undefined
    r.bedTempC = readableBlocks[5] === true ? d.bedTempC : undefined
    r.minHotendC = readableBlocks[5] === true ? d.minHotendC : undefined
    r.maxHotendC = readableBlocks[5] === true ? d.maxHotendC : undefined
    r.serialOrTrayId = readableBlocks[7] === true ? d.trayUidHex : undefined
    r.filamentLengthM = readableBlocks[11] === true ? d.filamentLengthM : undefined
    if (readableBlocks[1] === true) {
      if (d.materialId) r.extraFields.set('materialId', d.materialId)
      if (d.variantId) r.extraFields.set('variantId', d.variantId)
    }
    if (readableBlocks[9] === true && d.productionDate) r.extraFields.set('productionDate', d.productionDate)
    return r
  }
  async write(tag: ProtocolTag, config: MultiProtocolWriteConfig): Promise<MultiProtocolWriteOutcome> {
    const io = tag.classic
    if (!io) return new MultiProtocolWriteOutcome('UnsupportedChipForProtocol')
    if (!config.amsSession) throw new Error('AMS requires a Data48 write session')
    const out = await AmsWriteEngine.executeWrite(io, config.amsSession)
    const result = new MultiProtocolWriteOutcome(out.status,
      out.status === 'RequiresOverwriteConfirmation' ? hex(io.uid) : out.uidHex, out.detail, out)
    result.digest = out.digest
    return result
  }
}

class CrealityCfsTagEngineAdapter implements ProtocolAdapter {
  readonly ecosystem: E = E.CREALITY_CFS
  async inspect(tag: ProtocolTag): Promise<UnifiedDecodedTag | undefined> {
    const io = tag.classic
    if (!io) return undefined
    const r = new UnifiedDecodedTag(this.ecosystem, io.uid)
    const result = await CrealityCfsTagEngine.probeAndRead(io)
    if (!result) return undefined
    const d = result.data,
      m = CrealityMaterialCatalog.byId(d.materialId)
    r.materialType = m?.nameEn ?? d.materialId
    r.brandName = m?.brand
    r.colorHexes = ['#' + d.colorCode.slice(1) + 'FF']
    r.minHotendC = m?.minHotendC
    r.maxHotendC = m?.maxHotendC
    r.filamentLengthM = d.lengthMeters
    if (d.lengthMeters && d.lengthMeters > 0) {
      r.spoolWeightG = Math.round((d.lengthMeters * 1000) / 330)
    }
    r.serialOrTrayId = d.serial
    r.extraFields.set('encrypted', result.encrypted.toString())
    r.extraFields.set('materialId', d.materialId)
    return r
  }
  async write(tag: ProtocolTag, config: MultiProtocolWriteConfig): Promise<MultiProtocolWriteOutcome> {
    const io = tag.classic
    if (!io) return new MultiProtocolWriteOutcome('UnsupportedChipForProtocol')
    await CrealityCfsTagEngine.writeTag(
      io,
      CrealityMaterialCatalog.fromVariant(config.variant, config.customWeightG, config.serialNumber),
      config.encrypted, config
    )
    return new MultiProtocolWriteOutcome('Success', hex(io.uid))
  }
}

class QidiBoxTagEngineAdapter implements ProtocolAdapter {
  readonly ecosystem: E = E.QIDI_BOX
  async inspect(tag: ProtocolTag): Promise<UnifiedDecodedTag | undefined> {
    const io = tag.classic
    if (!io) return undefined
    const r = new UnifiedDecodedTag(this.ecosystem, io.uid)
    const d = await QidiBoxTagEngine.probeAndRead(io)
    if (!d) return undefined
    r.materialType = QidiMaterialCatalog.material(d.materialCode)?.nameEn
    r.brandName = QidiMaterialCatalog.manufacturer(d.manufacturerCode ?? 1).nameEn
    const color = QidiMaterialCatalog.color(d.colorCode)
    if (color) r.colorHexes = ['#' + color.rgbHex + 'FF']
    return r
  }
  async write(tag: ProtocolTag, config: MultiProtocolWriteConfig): Promise<MultiProtocolWriteOutcome> {
    const io = tag.classic
    if (!io) return new MultiProtocolWriteOutcome('UnsupportedChipForProtocol')
    await QidiBoxTagEngine.writeTag(io, QidiMaterialCatalog.fromVariant(config.variant), config)
    return new MultiProtocolWriteOutcome('Success', hex(io.uid))
  }
}

class SnapmakerTagDecoderAdapter implements ProtocolAdapter {
  readonly ecosystem: E = E.SNAPMAKER_U1
  async inspect(tag: ProtocolTag): Promise<UnifiedDecodedTag | undefined> {
    const io = tag.classic
    if (!io) return undefined
    const r = new UnifiedDecodedTag(this.ecosystem, io.uid)
    const result = await SnapmakerTagDecoder.probeAndRead(io),
      d = result.data
    r.materialType = d.mainType
    r.detailedType = d.subType && d.subType !== 'Reserved' ? (d.mainType + ' ' + d.subType).trim() : d.mainType
    r.brandName = d.vendor || d.manufacturer
    r.colorHexes = d.colorsRgb.map(
      (s: string) => '#' + s + d.alpha.toString(16).padStart(2, '0').toUpperCase()
    )
    r.minHotendC = d.minHotendC
    r.maxHotendC = d.maxHotendC
    r.bedTempC = d.bedTempC
    r.spoolWeightG = d.weightG
    r.diameterMm = d.diameterMm
    r.filamentLengthM = d.lengthMeters
    r.serialOrTrayId = d.tray > 0 ? d.tray.toString() : d.sku.toString()
    r.isReadOnlyStockSignature = true
    r.signatureStatus = d.signature === 'ABSENT' ? 'UNSIGNED' : d.signature === 'UNKNOWN_KEY' ? 'UNKNOWN' : d.signature
    r.extraFields.set('signature', d.signature)
    r.rawData48 = result.backup.data48()
    r.firmwareDump = result.backup.firmwareDump()
    return r
  }
  async write(tag: ProtocolTag, config: MultiProtocolWriteConfig): Promise<MultiProtocolWriteOutcome> {
    const io = tag.classic
    if (!io) return new MultiProtocolWriteOutcome('UnsupportedChipForProtocol')
    return new MultiProtocolWriteOutcome('ReadOnlyStockProtocol')
  }
}

class AnycubicAceTagEngineAdapter implements ProtocolAdapter {
  readonly ecosystem: E = E.ANYCUBIC_ACE
  async inspect(tag: ProtocolTag): Promise<UnifiedDecodedTag | undefined> {
    const io = tag.ntag
    if (!io) return undefined
    const r = new UnifiedDecodedTag(this.ecosystem, io.uid)
    const d = await AnycubicAceTagEngine.probeAndRead(io)
    if (!d) return undefined
    r.materialType = d.material
    r.colorHexes = ['#' + d.rgbaHex]
    r.spoolWeightG = d.weightG
    r.diameterMm = d.diameterMm
    r.minHotendC = d.nozzleMinC
    r.maxHotendC = d.nozzleMaxC
    r.bedTempC = d.bedMaxC
    r.brandName = d.brand
    r.filamentLengthM = d.lengthM
    r.serialOrTrayId = d.sku
    return r
  }
  async write(tag: ProtocolTag, config: MultiProtocolWriteConfig): Promise<MultiProtocolWriteOutcome> {
    const io = tag.ntag
    if (!io) return new MultiProtocolWriteOutcome('UnsupportedChipForProtocol')
    await AnycubicAceTagEngine.writeTag(
      io,
      AnycubicSkuCatalog.fromVariant(config.variant, config.customWeightG), config
    )
    return new MultiProtocolWriteOutcome('Success', hex(io.uid))
  }
}

class ElegooTagEngineAdapter implements ProtocolAdapter {
  readonly ecosystem: E = E.ELEGOO
  async inspect(tag: ProtocolTag): Promise<UnifiedDecodedTag | undefined> {
    const io = tag.ntag
    if (!io) return undefined
    const r = new UnifiedDecodedTag(this.ecosystem, io.uid)
    const d = await ElegooTagEngine.probeAndRead(io)
    if (!d) return undefined
    r.materialType = d.material
    r.colorHexes = ['#' + d.rgbaHex]
    r.spoolWeightG = d.weightG
    r.diameterMm = d.diameterMm
    r.minHotendC = d.nozzleMinC
    r.maxHotendC = d.nozzleMaxC
    r.bedTempC = d.bedMaxC
    r.brandName = 'Elegoo'
    r.detailedType = d.subtype
    r.serialOrTrayId = d.filamentCode?.toString()
    r.extraFields.set('format', d.format ?? 'CANVAS')
    return r
  }
  async write(tag: ProtocolTag, config: MultiProtocolWriteConfig): Promise<MultiProtocolWriteOutcome> {
    const io = tag.ntag
    if (!io) return new MultiProtocolWriteOutcome('UnsupportedChipForProtocol')
    await ElegooTagEngine.writeTag(
      io,
      ElegooMaterialCatalog.fromVariant(config.variant, config.customWeightG), config
    )
    return new MultiProtocolWriteOutcome('Success', hex(io.uid))
  }
}

class OpenPrintTagEngineAdapter implements ProtocolAdapter {
  readonly ecosystem: E = E.OPEN_PRINT_TAG
  async inspect(tag: ProtocolTag): Promise<UnifiedDecodedTag | undefined> {
    const io = tag.nfcV
    if (!io) return undefined
    const r = new UnifiedDecodedTag(this.ecosystem, io.uid)
    const d = await OpenPrintTagEngine.probeAndRead(io)
    r.materialType = d.materialAbbreviation
    r.detailedType = d.materialName
    r.brandName = d.brandName
    const rawWeight = d.actualWeightG ?? d.nominalWeightG
    r.spoolWeightG = rawWeight !== undefined ? Math.round(rawWeight) : undefined
    r.remainingWeightG = d.remainingWeightG !== undefined ? Math.round(d.remainingWeightG) : undefined
    r.diameterMm = d.diameterMm
    r.minHotendC = d.minHotendC
    r.maxHotendC = d.maxHotendC
    r.bedTempC = d.maxBedC
    r.serialOrTrayId = d.gtin?.toString()
    if (d.primaryRgbaHex)
      r.colorHexes = [d.primaryRgbaHex].concat(d.secondaryRgbaHex ?? []).map((s: string) => '#' + s)
    return r
  }
  async write(tag: ProtocolTag, config: MultiProtocolWriteConfig): Promise<MultiProtocolWriteOutcome> {
    const io = tag.nfcV
    if (!io) return new MultiProtocolWriteOutcome('UnsupportedChipForProtocol')
    const d = OpenPrintTagEngine.fromFilamentVariant(config.variant, config.customWeightG)
    if (config.remainingWeightG !== undefined)
      d.consumedGrams = (config.customWeightG ?? config.variant.defaultWeightG) - config.remainingWeightG
    await OpenPrintTagEngine.writeTag(io, d, config)
    return new MultiProtocolWriteOutcome('Success', hex(io.uid))
  }
}

class OpenTag3DTagEngineAdapter implements ProtocolAdapter {
  readonly ecosystem: E = E.OPEN_TAG_3D
  async inspect(tag: ProtocolTag): Promise<UnifiedDecodedTag | undefined> {
    const io = tag.ntag
    if (!io) return undefined
    const r = new UnifiedDecodedTag(this.ecosystem, io.uid)
    const d = await OpenTag3DTagEngine.probeAndRead(io)
    r.materialType = d.material
    const mod = d.modifiers?.trim()
    r.detailedType = mod ? (d.material + ' ' + mod).trim() : undefined
    r.brandName = d.manufacturer
    r.spoolWeightG = d.weightG
    r.diameterMm = d.diameterMm
    r.minHotendC = d.minHotendC
    r.maxHotendC = d.maxHotendC
    r.bedTempC = d.bedTempC
    r.colorHexes = [d.primaryRgbaHex].concat(d.secondaryRgbaHex ?? []).map((s: string) => '#' + s)
    return r
  }
  async write(tag: ProtocolTag, config: MultiProtocolWriteConfig): Promise<MultiProtocolWriteOutcome> {
    const io = tag.ntag
    if (!io) return new MultiProtocolWriteOutcome('UnsupportedChipForProtocol')
    await OpenTag3DTagEngine.writeTag(
      io,
      OpenTag3DTagEngine.fromFilamentVariant(config.variant, config.customWeightG), config
    )
    return new MultiProtocolWriteOutcome('Success', hex(io.uid))
  }
}

class OpenSpoolTagEngineAdapter implements ProtocolAdapter {
  readonly ecosystem: E = E.OPEN_SPOOL
  async inspect(tag: ProtocolTag): Promise<UnifiedDecodedTag | undefined> {
    const io = tag.ntag
    if (!io) return undefined
    const r = new UnifiedDecodedTag(this.ecosystem, io.uid)
    const d = await OpenSpoolTagEngine.probeAndRead(io)
    r.materialType = d.type
    r.brandName = d.brand
    r.colorHexes = ['#' + d.colorHex + 'FF']
    r.minHotendC = d.minTemp
    r.maxHotendC = d.maxTemp
    return r
  }
  async write(tag: ProtocolTag, config: MultiProtocolWriteConfig): Promise<MultiProtocolWriteOutcome> {
    const io = tag.ntag
    if (!io) return new MultiProtocolWriteOutcome('UnsupportedChipForProtocol')
    await OpenSpoolTagEngine.writeTag(io, OpenSpoolTagEngine.fromFilamentVariant(config.variant), undefined, config)
    return new MultiProtocolWriteOutcome('Success', hex(io.uid))
  }
}

class TigerTagEngineAdapter implements ProtocolAdapter {
  readonly ecosystem: E = E.TIGER_TAG
  async inspect(tag: ProtocolTag): Promise<UnifiedDecodedTag | undefined> {
    const io = tag.ntag
    if (!io) return undefined
    const r = new UnifiedDecodedTag(this.ecosystem, io.uid)
    const d = await TigerTagEngine.probeAndRead(io)
    r.materialType = TigerTagCodec.materials.get(d.materialId)
    if (d.brandId === 35123) r.brandName = 'Bambu Lab'
    r.spoolWeightG = d.weightG !== undefined ? Math.round(d.weightG) : undefined
    r.filamentLengthM = d.lengthM !== undefined ? Math.round(d.lengthM) : undefined
    r.diameterMm = d.diameterMm
    r.minHotendC = d.minHotendC
    r.maxHotendC = d.maxHotendC
    r.bedTempC = d.maxBedC
    const tigerColors: string[] = ['#' + d.primaryRgbaHex]
    if (d.secondRgbHex && d.secondRgbHex !== '000000') tigerColors.push('#' + d.secondRgbHex + 'FF')
    if (d.thirdRgbHex && d.thirdRgbHex !== '000000') tigerColors.push('#' + d.thirdRgbHex + 'FF')
    r.colorHexes = tigerColors
    r.serialOrTrayId = d.productId !== undefined && d.productId !== 0xffffffff ? d.productId.toString() : undefined
    if (d.message) r.extraFields.set('message', d.message)
    return r
  }
  async write(tag: ProtocolTag, config: MultiProtocolWriteConfig): Promise<MultiProtocolWriteOutcome> {
    const io = tag.ntag
    if (!io) return new MultiProtocolWriteOutcome('UnsupportedChipForProtocol')
    await TigerTagEngine.writeTag(
      io,
      TigerTagEngine.fromFilamentVariant(config.variant, config.customWeightG), config
    )
    return new MultiProtocolWriteOutcome('Success', hex(io.uid))
  }
}

export class ProtocolAdapterBootstrap {
  static registerAll(registry: ProtocolAdapterRegistry = defaultRegistry): ProtocolAdapterRegistry {
    const adapters: ProtocolAdapter[] = [
      new AmsWriteEngineAdapter(),
      new CrealityCfsTagEngineAdapter(),
      new QidiBoxTagEngineAdapter(),
      new SnapmakerTagDecoderAdapter(),
      new AnycubicAceTagEngineAdapter(),
      new ElegooTagEngineAdapter(),
      new OpenPrintTagEngineAdapter(),
      new OpenTag3DTagEngineAdapter(),
      new OpenSpoolTagEngineAdapter(),
      new TigerTagEngineAdapter()
    ]
    for (const a of adapters) if (!registry.isRegistered(a.ecosystem)) registry.register(a)
    return registry
  }
}
