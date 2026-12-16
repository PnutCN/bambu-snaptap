// SPDX-License-Identifier: GPL-3.0-or-later
import { HarmonyDesignTokens as D } from '../theme/HarmonyDesignTokens'
import { AppSettings, BackupSummary, FilamentVariant, HardwareState as State, PrinterEcosystem as Eco,
  TagAction, StudioAppearance, UiServices, UnifiedDecodedTag } from './UiModels'
import { allowManagement, formattedGrams, sectorGridAvailable, sectorKind } from './StudioPresentation'
import { WaitingPulse, FactRow, formatSpoolTime, StatusPill, StatusTone } from './Shared'
import { hardwareLabel } from './NfcHardwareGuardBanner'
import { capability, chipLabel, protocol, protocols, Protocol } from './Ecosystems'
import { FilamentVisual } from './SwatchView'
import { Glyph, StudioGlyph } from './StudioGlyph'
import { SpoolHero } from './SpoolHero'

@ComponentV2
struct TapIllustration {
  @Param archive: boolean = false
  @Param waiting: boolean = false
  @Local private appearance: StudioAppearance = UiServices.appearance
  private ctx: CanvasRenderingContext2D = new CanvasRenderingContext2D(new RenderingContextSettings(true))

  @Monitor('appearance.dark', 'archive')
  draw(): void {
    const c = this.ctx
    if (!c.width) return
    const ink = this.appearance.dark ? '#90DAC4' : '#203E36'
    const jade = this.appearance.dark ? '#63E4BA' : '#006A50'
    c.clearRect(0, 0, 168, 132)
    if (this.archive) return
    c.save()
    c.translate(119, 63)
    c.rotate(0.23)
    c.fillStyle = ink
    c.beginPath()
    c.moveTo(-16, -49)
    c.lineTo(16, -49)
    c.quadraticCurveTo(27, -49, 27, -38)
    c.lineTo(27, 38)
    c.quadraticCurveTo(27, 49, 16, 49)
    c.lineTo(-16, 49)
    c.quadraticCurveTo(-27, 49, -27, 38)
    c.lineTo(-27, -38)
    c.quadraticCurveTo(-27, -49, -16, -49)
    c.fill()
    c.fillStyle = this.appearance.dark ? '#213631' : '#EAF0ED'
    for (let i = 0; i < 2; i++) {
      c.beginPath()
      c.arc(-16, -38 + 13 * i, 4.5, 0, Math.PI * 2)
      c.fill()
    }
    c.restore()
    c.lineWidth = 3
    c.strokeStyle = jade
    for (const radius of [16, 26]) {
      c.beginPath()
      c.arc(62, 62, radius, -1.17, -0.26)
      c.stroke()
    }
  }

  build() {
    Stack({ alignContent: Alignment.TopStart }) {
      Canvas(this.ctx).width(168).height(132).onReady(() => this.draw())
      if (this.archive) {
        Stack() {
          StudioGlyph({ icon: Glyph.Nfc, diameter: 42, tint: D.brandText })
        }.width(72).height(88).backgroundColor(D.card).borderRadius(20)
          .shadow(ShadowStyle.OUTER_DEFAULT_SM).rotate({ angle: 12 }).position({ x: 76, y: 12 })
      }
      FilamentVisual({ mode: 'hero', colorsHex: ['#10A57C'], visualWidth: 106, visualHeight: 85 })
        .position({ x: 0, y: 44 })
      if (!this.archive) {
        Stack().width(12).height(12).borderRadius(6).backgroundColor(D.brand).border({ color: D.card, width: 2, radius: 6 }).position({ x: 56, y: 56 })
        if (this.waiting) {
          WaitingPulse().position({ x: 54, y: 54 })
        }
      }
    }.width(168).height(132).accessibilityLevel('no')
  }
}

@ComponentV2
export struct TapStage {
  @Require @Param state: State
  @Param waiting: boolean = false
  @Param locked: boolean = false
  @Param saved: boolean = false
  @Param compact: boolean = false
  @Param small: boolean = false
  @Param stageHeight: number = 320
  @Param message: ResourceStr = ''
  @Param error: boolean = false
  @Event scan: () => void = () => {}
  @Event cancel: () => void = () => {}
  @Event choose: () => void = () => {}
  @Event offline: () => void = () => {}
  @Event retry: () => void = () => {}

  private label(): Resource {
    if (this.waiting) return $r('app.string.cancel')
    if (this.state === State.Ready) return $r('app.string.inspect')
    if (this.state === State.NoClassic) return $r('app.string.studio_other')
    if (this.state === State.Disabled) return $r('app.string.inspector_change')
    if (this.state === State.NoHardware) return this.saved ? $r('app.string.view_backups') : $r('app.string.inspector_catalog')
    return $r('app.string.studio_retry')
  }

  private act(): void {
    if (this.waiting) this.cancel()
    else if (this.state === State.Ready) this.scan()
    else if (this.state === State.NoClassic) this.choose()
    else if (this.state === State.NoHardware) this.offline()
    else this.retry()
  }

  @Builder
  controls() {
    Column({ space: 8 }) {
      if (this.state !== State.Ready && !this.waiting) {
        Text(hardwareLabel(this.state)).fontSize(D.title).fontWeight(FontWeight.Bold).fontColor(D.ink)
        if (!this.compact && !this.small) {
          Text(this.state === State.NoHardware ? $r('app.string.no_hardware') :
            this.state === State.Disabled ? $r('app.string.nfc_off') : this.state === State.NoClassic ?
              $r('app.string.no_classic') : $r('app.string.inspector_stage_hint'))
            .fontSize(D.body).fontColor(D.muted).textAlign(TextAlign.Center)
        }
      } else {
        Text($r('app.string.inspector_stage')).fontSize(D.title).fontColor(D.ink).fontWeight(FontWeight.Bold)
      }
      if (this.waiting || this.state === State.Ready) {
        Text(this.message || $r('app.string.inspector_stage_hint')).fontSize(D.body)
          .fontColor(this.error ? D.dangerText : D.muted).textAlign(TextAlign.Center)
      }
      Button(this.label()).width('100%').height(48).fontColor(D.brandOn).backgroundColor(D.brand)
        .margin({ top: 8 }).shadow({ radius: 14, color: '#2E006A50', offsetY: 5 })
        .enabled(!this.locked || this.waiting).onClick(() => this.act())
    }.width('100%')
  }

  build() {
    Column({ space: 12 }) {
      if (this.small) {
        StudioGlyph({ icon: Glyph.Nfc, diameter: 42, tint: D.brandText })
        this.controls()
      } else if (this.compact) {
        Row({ space: 12 }) {
          TapIllustration({ archive: this.state !== State.Ready, waiting: this.waiting })
          Column() { this.controls() }.layoutWeight(1)
        }.width('100%')
      } else {
        Stack() {
          ForEach(this.stageHeight > 390 ? [138, 186, 234] : [118, 148, 178], (size: number) => {
            Column().width(size).height(size).borderRadius(size / 2)
              .border({ width: 1, color: D.edge, radius: size / 2 })
          })
          TapIllustration({ archive: this.state !== State.Ready, waiting: this.waiting })
            .scale({ x: 1.2, y: 1.2 })
        }.width('100%').height(this.stageHeight > 390 ? 236 : 184)
        this.controls()
      }
    }.width('100%').constraintSize({ minHeight: this.small ? 184 : this.compact ? 156 : this.stageHeight })
      .justifyContent(FlexAlign.Center).padding(this.small ? 12 : 20).borderRadius(D.groupRadius).clip(true)
      .linearGradient({ angle: 150, colors: [[D.brandTint, 0], [D.mist, 0.56], [D.card, 1]] })
      .border({ width: 0.75, color: D.edge, radius: D.groupRadius })
  }
}

@ComponentV2
export struct CapabilityCard {
  @Require @Param ecosystem: Eco
  @Param enabledControl: boolean = true
  @Event choose: () => void = () => {}

  build() {
    Column({ space: 4 }) {
      Row({ space: 10 }) {
        StudioGlyph({ icon: Glyph.Nfc, diameter: 24, tint: D.brandText })
        Text($r('app.string.inspector_capability')).fontSize(D.subtitle).fontColor(D.ink).fontWeight(FontWeight.Bold)
      }.margin({ bottom: 12 })
      Row({ space: 8 }) {
        Text(protocol(this.ecosystem).name).fontSize(D.subtitle).fontColor(D.ink).fontWeight(FontWeight.Medium).layoutWeight(1)
        StudioGlyph({ icon: Glyph.Next, tint: D.muted })
      }.width('100%').constraintSize({ minHeight: 48 }).enabled(this.enabledControl).onClick(() => this.choose())
      Text(capability(this.ecosystem)).fontSize(D.body).fontColor(D.brandText)
      Divider().color(D.divider).margin({ top: 16, bottom: 8 })
      FactRow({ label: $r('app.string.inspector_chip'), value: chipLabel(protocol(this.ecosystem).chip) })
      if (this.ecosystem === Eco.AMS_COMPATIBLE) {
        FactRow({ label: $r('app.string.inspector_supported'), value: 'FUID / CUID' })
      }
    }.width('100%').alignItems(HorizontalAlign.Start).padding(20).borderRadius(D.groupRadius).backgroundColor(D.card)
      .border({ width: 0.75, color: D.edge, radius: D.groupRadius })
      .shadow({ radius: 12, offsetY: 4, color: '#08002119' })
  }
}

@ComponentV2
export struct BackupShelf {
  @Require @Param summaries: BackupSummary[]
  @Require @Param values: string[]
  @Param failed: boolean = false
  @Param loading: boolean = false
  @Event reload: () => void = () => {}
  @Local private all: boolean = false
  @Local private chosen: number = -1
  @Local private opened: number = -1

  @Monitor('values', 'loading')
  reset(): void {
    this.all = false
    this.chosen = -1
    this.opened = -1
  }

  private name(id: Eco): Resource {
    return protocols.find((p: Protocol) => p.id === id)?.name ?? $r('app.string.inspector_unknown')
  }

  build() {
    Column({ space: 8 }) {
      Row({ space: 10 }) {
        StudioGlyph({ icon: Glyph.Archive, diameter: 24, tint: D.brandText })
        Text(this.failed || this.loading ? $r('app.string.inspector_backups') :
          $r('app.string.inspector_backup_title', this.summaries.length)).fontSize(D.subtitle)
          .fontWeight(FontWeight.Bold).fontColor(D.ink)
      }.margin({ bottom: 8 })
      if (this.loading) {
        LoadingProgress().width(24).height(24)
      } else if (this.failed) {
        Text($r('app.string.inspector_backup_error')).fontSize(D.body).fontColor(D.dangerText)
        Button($r('app.string.retry')).height(48).backgroundColor(D.brandTint).fontColor(D.brandText).onClick(() => this.reload())
      } else if (!this.summaries.length) {
        Text($r('app.string.inspector_no_backup')).fontSize(D.body).fontColor(D.muted).lineHeight(22)
          .width('100%').padding(16).backgroundColor(D.neutralTint).borderRadius(D.cardRadius)
      } else {
        ForEach(this.summaries.slice(0, this.all ? this.summaries.length : 5), (item: BackupSummary) => {
          Row({ space: 8 }) {
            Column({ space: 4 }) {
              Text(this.name(item.ecosystem)).fontSize(D.body).fontColor(D.ink)
              Text(formatSpoolTime(item.time)).fontSize(D.micro).fontColor(D.muted)
            }.alignItems(HorizontalAlign.Start).layoutWeight(1)
            Text('••••' + item.suffix).fontSize(D.body).fontColor(D.muted)
            StudioGlyph({ icon: this.chosen === item.index ? Glyph.Down : Glyph.Next, diameter: 16, tint: D.muted })
          }.width('100%').constraintSize({ minHeight: 56 }).accessibilityGroup(true).onClick(() => {
            this.chosen = this.chosen === item.index ? -1 : item.index
            this.opened = -1
          })
          if (this.chosen === item.index) {
            if (this.opened === item.index) {
              Text($r('app.string.inspector_backup_privacy')).fontSize(D.body).fontColor(D.warningText)
              Text(this.values[item.index]).fontSize(D.micro).fontColor(D.ink).wordBreak(WordBreak.BREAK_ALL)
                .copyOption(CopyOptions.LocalDevice).width('100%')
            } else {
              Button($r('app.string.inspector_full_backup')).height(48).fontColor(D.brandText).backgroundColor(D.brandTint)
                .onClick(() => { this.opened = item.index })
            }
          }
        }, (item: BackupSummary) => [item.index, item.time, item.suffix].join('-'))
        if (this.summaries.length > 5) {
          Button(this.all ? $r('app.string.collapse') : $r('app.string.inspector_all_backups'))
            .height(48).backgroundColor(Color.Transparent).fontColor(D.brandText)
            .onClick(() => { this.all = !this.all; this.opened = -1; this.chosen = -1 })
        }
      }
    }.width('100%').alignItems(HorizontalAlign.Start).padding(20).borderRadius(D.groupRadius).backgroundColor(D.card)
      .border({ width: 0.75, color: D.edge, radius: D.groupRadius })
      .shadow({ radius: 12, offsetY: 4, color: '#08002119' })
  }
}

@ComponentV2
export struct TagDashboard {
  @Require @Param tag: UnifiedDecodedTag
  @Require @Param settings: AppSettings
  @Param variant: FilamentVariant | undefined = undefined
  @Param locked: boolean = false
  @Param managing: boolean = false
  @Param ready: boolean = true
  @Param message: ResourceStr = ''
  @Param error: boolean = false
  @Event action: (kind: TagAction) => void = () => {}
  @Event again: () => void = () => {}
  @Event compare: () => void = () => {}
  @Local private expanded: boolean = false

  private signature(): Resource {
    switch (this.tag.signatureStatus) {
      case 'VALID': return $r('app.string.inspector_signature_valid')
      case 'UNSIGNED': return $r('app.string.inspector_signature_unsigned')
      case 'INVALID': return $r('app.string.inspector_signature_invalid')
      default: return $r('app.string.inspector_unknown_signature')
    }
  }

  @Builder
  identification() {
    if (this.tag.serialOrTrayId) FactRow({ label: $r('app.string.inspector_serial'), value: this.tag.serialOrTrayId })
    if (this.tag.materialId) FactRow({ label: $r('app.string.inspector_material_id'), value: this.tag.materialId })
    if (this.tag.variantId) FactRow({ label: $r('app.string.inspector_variant_id'), value: this.tag.variantId })
    if (this.tag.productionDate) FactRow({ label: $r('app.string.inspector_date'), value: this.tag.productionDate })
    if (this.tag.amsAccessMode) FactRow({ label: $r('app.string.inspector_access'), value: this.tag.amsAccessMode })
  }

  @Builder
  management(kind: TagAction, title: Resource) {
    if (this.ready && !this.locked && allowManagement(this.tag, this.settings, kind)) {
      Button(title).height(48).width('100%').fontColor(D.dangerText).backgroundColor(D.dangerTint)
        .onClick(() => this.action(kind))
    }
  }

  build() {
    Column({ space: 12 }) {
      if (this.variant) StatusPill({ text: $r('app.string.inspector_match') })
      SpoolHero({ variant: this.variant, primary: this.tag.detailedType || this.tag.materialType || protocol(this.tag.ecosystem).name,
        identityId: this.tag.matchedVariantId ?? '', actualColors: this.tag.colorHexes })
      FactRow({ label: protocol(this.tag.ecosystem).name, value: this.tag.techLabel === protocol(this.tag.ecosystem).chip ?
        chipLabel(protocol(this.tag.ecosystem).chip) : this.tag.techLabel })
      if (this.tag.isReadOnlyStockSignature) StatusPill({ text: $r('app.string.signature'), tone: StatusTone.Neutral })
      if (this.tag.signatureStatus) {
        StatusPill({ text: this.signature(), tone: this.tag.signatureStatus === 'INVALID' ? StatusTone.Danger :
          this.tag.signatureStatus === 'VALID' ? StatusTone.Safe : StatusTone.Neutral })
      }
      Row({ space: 8 }) {
        Text($r('app.string.inspector_identity')).fontSize(D.body).fontColor(D.muted).layoutWeight(1)
        Text('UID ' + (this.expanded ? this.tag.uidHex : '••••' + this.tag.uidHex.slice(-4)))
          .fontSize(D.body).fontColor(D.ink).layoutWeight(2).textAlign(TextAlign.End).wordBreak(WordBreak.BREAK_ALL)
        StudioGlyph({ icon: this.expanded ? Glyph.Down : Glyph.Next, diameter: 16, tint: D.muted })
      }.width('100%').constraintSize({ minHeight: 48 }).onClick(() => { this.expanded = !this.expanded })
      if (this.expanded) this.identification()
      if (this.message) Text(this.message).fontSize(D.body).fontColor(this.error ? D.dangerText : D.muted)
      if (this.managing) {
        Button($r('app.string.cancel')).height(48).onClick(() => this.again())
      } else {
        Column({ space: 6 }) {
          Button($r('app.string.backup')).height(48).width('100%').fontColor(D.brandOn).backgroundColor(D.brand)
            .onClick(() => this.action(TagAction.Backup))
          Button(this.variant && this.tag.ecosystem !== Eco.SNAPMAKER_U1 && !this.tag.isReadOnlyStockSignature ?
            !this.ready ? $r('app.string.write_rename') :
            $r('app.string.inspector_write_same') : $r('app.string.snap_browse_catalog'))
            .height(48).width('100%').fontColor(D.brandText).backgroundColor(D.brandTint).onClick(() => this.compare())
          Button($r('app.string.inspector_again')).height(48).width('100%').fontColor(D.brandText)
            .backgroundColor(Color.Transparent).onClick(() => this.again())
          this.management(TagAction.Wipe, $r('app.string.wipe'))
          this.management(TagAction.Restore, $r('app.string.inspector_restore'))
        }.width('100%').enabled(!this.locked)
      }
    }.width('100%').alignItems(HorizontalAlign.Start).padding(20).borderRadius(D.groupRadius).backgroundColor(D.card)
      .border({ width: 0.75, color: D.edge, radius: D.groupRadius })
      .shadow({ radius: 12, offsetY: 4, color: '#08002119' })
  }
}

interface Reading {
  label: Resource
  value: string
  gauge?: number
}

@ComponentV2
export struct PhysicalGrid {
  @Require @Param tag: UnifiedDecodedTag
  @Local private widthVp: number = 320
  @Local private selected: number = 0

  @Computed
  get readings(): Reading[] {
    const t = this.tag
    const low = t.minHotendC ?? 0
    const high = t.maxHotendC ?? 0
    const net = t.spoolWeightG ?? 0
    const result: Reading[] = []
    if (low > 0 || high > 0) {
      result.push({ label: $r('app.string.studio_nozzle'),
        value: (low > 0 && high > 0 ? low + '–' + high : low > 0 ? '≥ ' + low : '≤ ' + high) + ' °C' })
    }
    if (t.bedTempC && t.bedTempC > 0) result.push({ label: $r('app.string.studio_bed'), value: t.bedTempC + ' °C' })
    if (net > 0) result.push({ label: $r('app.string.studio_weight'), value: formattedGrams(net) })
    if (t.remainingWeightG !== undefined && t.remainingWeightG >= 0) {
      result.push({ label: $r('app.string.remaining_label'), value: formattedGrams(t.remainingWeightG),
        gauge: net > 0 && net >= t.remainingWeightG ? 100 * t.remainingWeightG / net : undefined })
    }
    if (t.filamentLengthM && t.filamentLengthM > 0) {
      result.push({ label: $r('app.string.inspector_length'), value: t.filamentLengthM + ' m' })
    }
    return result
  }

  private meaning(code: string): Resource {
    switch (sectorKind(code)) {
      case '878787': return $r('app.string.inspector_sector_original')
      case '8F0787': return $r('app.string.inspector_sector_reuse')
      case 'FF0780': return $r('app.string.inspector_sector_factory')
      case '07878F': return $r('app.string.inspector_sector_full')
      case 'LOCKED': return $r('app.string.inspector_sector_locked')
      default: return $r('app.string.inspector_unknown')
    }
  }

  private code(raw: string): string {
    const hex = raw.replace(/\s/g, '').toUpperCase()
    return /^[A-F0-9]{6}$/.test(hex) ? hex.slice(0, 2) + ' ' + hex.slice(2, 4) + ' ' + hex.slice(4) : raw
  }

  private label(index: number, raw: string): Resource {
    const manager = this.getUIContext().getHostContext()?.resourceManager
    try {
      return $r('app.string.inspector_sector_a11y', index, this.code(raw), manager?.getStringSync(this.meaning(raw).id) ?? '')
    } catch {
      return this.meaning(raw)
    }
  }

  @Builder
  tile(index: number, raw: string) {
    Button({ type: ButtonType.Normal }) {
      Column({ space: 2 }) {
        Text(String(index).padStart(2, '0')).fontSize(D.body).fontColor(D.ink).fontFeature(D.tabularFeature)
        StudioGlyph({ icon: ['LOCKED', '07878F'].includes(sectorKind(raw)) ? Glyph.Lock :
          sectorKind(raw) === 'UNKNOWN' ? Glyph.Warning : sectorKind(raw) === '8F0787' ? Glyph.Rescan : Glyph.Info,
          diameter: 16, tint: ['LOCKED', '07878F', 'UNKNOWN'].includes(sectorKind(raw)) ? D.warningText : D.infoText })
      }.padding(6)
    }.layoutWeight(1).constraintSize({ minWidth: 48, minHeight: 48 }).borderRadius(12)
      .border({ color: this.selected === index ? D.brand : D.divider, width: this.selected === index ? 2 : 1, radius: 12 })
      .backgroundColor(this.selected === index ? D.brandTint : D.neutralTint).accessibilityText(this.label(index, raw))
      .onClick(() => { this.selected = index })
  }

  @Builder
  matrix(modes: string[]) {
    Column({ space: 8 }) {
      ForEach([0, 1, 2, 3], (row: number) => {
        Row({ space: 8 }) {
          ForEach([0, 1, 2, 3], (col: number) => {
            this.tile(row * 4 + col, modes[row * 4 + col])
          })
        }.width('100%')
      })
      Text(this.label(this.selected, modes[this.selected])).fontColor(D.ink).fontSize(D.body)
    }.width(Math.max(216, this.widthVp - 32))
  }

  build() {
    Column({ space: 12 }) {
      if (this.readings.length) {
        Text($r('app.string.inspector_physical')).fontSize(D.cardTitle).fontColor(D.ink).fontWeight(FontWeight.Medium)
        GridRow({ columns: this.widthVp < 280 || UiServices.appearance.fontScale > 1.3 ? 1 : 2, gutter: 8 }) {
          ForEach(this.readings, (item: Reading) => {
            GridCol() {
              Column({ space: 4 }) {
                Text(item.label).fontSize(D.micro).fontColor(D.muted)
                Text(item.value).fontSize(D.cardTitle).fontColor(D.ink)
                if (item.gauge !== undefined) {
                  Progress({ value: item.gauge, total: 100 }).width('100%').color(D.gauge).backgroundColor(D.track)
                    .style({ strokeWidth: 6 })
                }
              }.width('100%').constraintSize({ minHeight: 72 }).alignItems(HorizontalAlign.Start)
                .padding(12).backgroundColor(D.neutralTint).borderRadius(12)
            }
          })
        }
      }
      if (this.tag.sectorModes?.length) {
        Text($r('app.string.inspector_sector_grid')).fontSize(D.cardTitle).fontColor(D.ink)
        if (sectorGridAvailable(this.tag)) {
          Scroll() { this.matrix(this.tag.sectorModes!) }.scrollable(ScrollDirection.Horizontal).scrollBar(BarState.Off).width('100%')
        } else {
          ForEach(this.tag.sectorModes, (raw: string, index: number) => {
            FactRow({ label: $r('app.string.inspector_sector_num', index), value: this.code(raw) })
          }, (raw: string, index: number) => String(index) + raw)
        }
      }
    }.width('100%').alignItems(HorizontalAlign.Start)
      .padding(this.readings.length || this.tag.sectorModes?.length ? 16 : 0)
      .backgroundColor(D.card).borderRadius(D.groupRadius)
      .onAreaChange((_old: Area, area: Area) => { this.widthVp = Number(area.width) })
  }
}
