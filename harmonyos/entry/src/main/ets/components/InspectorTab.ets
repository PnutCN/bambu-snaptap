// SPDX-License-Identifier: GPL-3.0-or-later
import { common } from '@kit.AbilityKit'
import { LengthMetrics } from '@kit.ArkUI'
import { HarmonyDesignTokens as D } from '../theme/HarmonyDesignTokens'
import { pageHorizontalMargin, useSideRailTabs, resolvePaneBudget } from '../theme/BreakpointSystem'
import { connectWindowLayout, WindowLayoutState } from '../theme/WindowLayoutStore'
import { HardwareState, TagChipFamily, BackupSummary, recentBackups, AppSettings, defaults, FilamentVariant, PrinterEcosystem as Eco, TagAction, UiServices, UnifiedDecodedTag, WriteStatus } from './UiModels'
import { formatSpoolTime, bilingualTitle, DetailText, sectionHeader, StatusPill, StatusTone } from './Shared'
import { chipLabel, protocol } from './Ecosystems'
import { FilamentSwatch } from './SwatchView'

@ComponentV2
export struct InspectorTab {
  @Param settings: AppSettings = defaults()
  @Param locked: boolean = false
  @Event confirmRecovery: (message: Resource, accept: () => void) => void = () => {}
  @Local private netHeight: number = 0
  private readerEpoch: number = -1
  @Param active: boolean = false
  @Param ecosystem: Eco = Eco.AMS_COMPATIBLE
  @Param catalog: FilamentVariant[] = []
  @Param hardware: HardwareState = HardwareState.Unknown
  @Event refresh: () => void = () => {}
  @Event cloneVariant: (variant: FilamentVariant) => void = () => {}

  @Local layout: WindowLayoutState = connectWindowLayout()
  @Local private decoded: UnifiedDecodedTag | undefined = undefined
  @Local private notice: Resource = $r('app.string.inspect_hint')
  @Local private noticeIsError: boolean = false
  @Local private busy: boolean = false
  @Local private pulse: boolean = false
  @Local private backups: string[] = []
  @Local private viewing: number = -1
  @Local private expanded: boolean = false
  @Local private largeText: boolean = false
  private backupVersion: number = 0

  @Computed
  get summaries(): BackupSummary[] { return recentBackups(this.backups) }

  @Monitor('layout.metrics')
  updateTextSize(): void {
    const context = this.getUIContext().getHostContext() as common.UIAbilityContext | undefined
    this.largeText = (context?.config.fontSizeScale ?? 1) > 1.15
  }

  aboutToAppear(): void {
    this.updateTextSize()
    if (this.active) this.loadBackups()
  }
  private generation: number = 0

  @Monitor('active', 'ecosystem')
  onScopeChanged(): void {
    this.invalidate()
    if (this.active) this.loadBackups()
  }

  private invalidate(): void {
    this.generation++
    this.backupVersion++
    this.viewing = -1
    this.backups = []
    if (this.busy) {
      UiServices.actions?.cancelInspector(this.readerEpoch)
    }
    this.busy = false
    this.pulse = false
    this.decoded = undefined
    this.notice = $r('app.string.inspect_hint')
    this.noticeIsError = false
  }

  aboutToDisappear(): void {
    this.invalidate()
  }

  private async inspect(): Promise<void> {
    const port = UiServices.actions
    if (!this.active || this.locked || this.busy) return
    if (!port) {
      this.notice = $r('app.string.nfc_unavailable')
      this.noticeIsError = true
      return
    }
    const token = ++this.generation
    this.busy = true
    this.pulse = true
    this.decoded = undefined
    this.notice = $r('app.string.hold_tag')
    this.noticeIsError = false
    try {
      const pending = port.inspect(this.ecosystem)
      this.readerEpoch = port.session.tapEpoch
      const tag = await pending
      if (token === this.generation) {
        this.decoded = tag?.ecosystem === this.ecosystem ? tag : undefined
        this.noticeIsError = !this.decoded
        this.notice = this.decoded ? $r('app.string.inspected') :
          port.readerError() === 'NoClassic' ? $r('app.string.no_classic') :
            port.readerError() === 'Timeout' ? $r('app.string.reader_timeout') :
              port.readerError() ? $r('app.string.nfc_unavailable') : $r('app.string.wrong_chip')
      }
    } catch {
      if (token === this.generation) {
        this.notice = $r('app.string.operation_failed')
        this.noticeIsError = true
      }
    } finally {
      if (token === this.generation) {
        this.busy = false
        this.pulse = false
      }
    }
  }

  private async manage(tag: UnifiedDecodedTag, action: TagAction): Promise<void> {
    const port = UiServices.actions
    if (!port || !this.active || this.locked || this.busy || this.decoded?.uidHex !== tag.uidHex || tag.ecosystem !== this.ecosystem) {
      return
    }
    if (action !== TagAction.Backup && (tag.ecosystem !== Eco.AMS_COMPATIBLE ||
      !(action === TagAction.Wipe ? tag.canWipeCuid : tag.canRestoreCuid))) {
      return
    }
    const token = ++this.generation
    this.busy = true
    this.pulse = true
    this.noticeIsError = false
    this.notice = action === TagAction.Backup ? $r('app.string.saving') : $r('app.string.retap')
    try {
      const pending = port.manage(action, tag, this.settings)
      this.readerEpoch = port.session.tapEpoch
      const result = await pending
      if (token === this.generation) {
        this.noticeIsError = result.status !== WriteStatus.Success
        this.notice = result.status === WriteStatus.Success ? $r('app.string.verified') :
          result.status === WriteStatus.ReaderUnavailable ? $r('app.string.nfc_unavailable') :
            result.status === WriteStatus.WrittenLedgerFailed ? $r('app.string.written_ledger_failed') : $r('app.string.operation_failed')
        if (result.backup) await this.loadBackups()
        if (action !== TagAction.Backup) {
          this.decoded = undefined
        }
        this.refresh()
      }
    } catch {
      if (token === this.generation) {
        this.notice = $r('app.string.operation_failed')
        this.noticeIsError = true
      }
    } finally {
      if (token === this.generation) {
        this.busy = false
        this.pulse = false
      }
    }
  }

  private async loadBackups(): Promise<void> {
    const token = ++this.backupVersion
    try {
      const saved = await UiServices.actions?.listBackups() ?? []
      if (this.backupVersion !== token) return
      this.viewing = -1
      this.backups = saved
    } catch {
      if (this.backupVersion !== token) return
      this.notice = $r('app.string.storage_error')
      this.noticeIsError = true
    }
  }

  private confirm(tag: UnifiedDecodedTag, action: TagAction): void {
    this.confirmRecovery($r('app.string.confirm_recovery', tag.uidHex.slice(-4)), () => this.manage(tag, action))
  }

  private matchedVariant(tag: UnifiedDecodedTag): FilamentVariant | undefined {
    if (!tag.matchedVariantId) return undefined
    return this.catalog.find((v: FilamentVariant) => v.id === tag.matchedVariantId)
  }

  private sectorBg(mode: string): Resource {
    if (mode === '878787') return D.safeTint
    if (mode === '8F0787') return D.infoTint
    if (mode === 'FF0780') return D.warningTint
    return D.dangerTint
  }

  private sectorFg(mode: string): Resource {
    if (mode === '878787') return D.safeText
    if (mode === '8F0787') return D.infoText
    if (mode === 'FF0780') return D.warningText
    return D.dangerText
  }

  private hasThermalSpecs(tag: UnifiedDecodedTag): boolean {
    return (tag.minHotendC !== undefined && tag.maxHotendC !== undefined && tag.maxHotendC > 0) ||
      (tag.bedTempC !== undefined && tag.bedTempC > 0) ||
      (tag.spoolWeightG !== undefined && tag.spoolWeightG > 0) ||
      (tag.filamentLengthM !== undefined && tag.filamentLengthM > 0)
  }

  @Builder
  scanHeaderCard() {
    Column({ space: 14 }) {
      Row({ space: 12 }) {
        Stack() {
          Column()
            .width(52)
            .height(52)
            .borderRadius(26)
            .backgroundColor(D.brandTint)
            .scale({ x: this.busy && this.pulse ? 1.08 : 0.96, y: this.busy && this.pulse ? 1.08 : 0.96 })
            .opacity(this.busy && this.pulse ? 0.55 : 1)
            .animation(this.busy ? { duration: 1000, iterations: -1, playMode: PlayMode.Alternate, curve: Curve.EaseInOut } : undefined)
          if (this.busy) {
            LoadingProgress().width(26).height(26).color(D.brand)
          } else {
            Image($r('app.media.inspect')).width(26).height(26).fillColor(D.brandText)
          }
        }.width(52).height(52)

        Column({ space: 3 }) {
          Text(this.busy ? $r('app.string.hold_tag') : $r('app.string.inspector_wait_title'))
            .fontSize(D.cardTitle)
            .fontWeight(600)
            .fontColor(D.ink)
            .maxLines(1)
            .textOverflow({ overflow: TextOverflow.Ellipsis })
          Text(protocol(this.ecosystem).note)
            .fontSize(13)
            .fontColor(D.muted)
            .maxLines(2)
            .textOverflow({ overflow: TextOverflow.Ellipsis })
        }.layoutWeight(1).alignItems(HorizontalAlign.Start)

      }.width('100%').alignItems(VerticalAlign.Center)

      Divider().color(D.divider).strokeWidth(0.5)

      Text(this.notice)
        .fontSize(13)
        .fontColor(this.noticeIsError ? D.dangerText : D.muted)
        .width('100%')
        .lineHeight(19)

      Button(this.busy ? $r('app.string.cancel') : $r('app.string.inspect'))
        .enabled(this.busy || !this.locked)
        .height(D.touch)
        .width('100%')
        .fontSize(15)
        .fontWeight(600)
        .fontColor(this.busy ? D.ink : D.brandOn)
        .backgroundColor(this.busy ? D.cardElevated : D.brand)
        .borderRadius(D.pill)
        .onClick(() => {
          if (this.busy) {
            this.invalidate()
            this.loadBackups()
          } else {
            this.inspect()
          }
        })
    }
    .width('100%')
    .padding(16)
    .backgroundColor(D.card)
    .borderRadius(D.cardRadius)
    .border({ width: 0.5, color: D.divider })
  }

  @Builder
  decodedIdentityCard(tag: UnifiedDecodedTag) {
    Column({ space: 12 }) {
      Column({ space: 6 }) {
        Text('UID: ' + tag.uidHex)
          .fontSize(17)
          .fontWeight(FontWeight.Bold)
          .fontFamily('monospace')
          .fontFeature(D.tabularFeature)
          .fontColor(D.ink)
          .copyOption(CopyOptions.LocalDevice)

        Text(tag.techLabel + (tag.amsAccessMode ? ' · ACL ' + tag.amsAccessMode : ''))
          .fontSize(12)
          .fontFamily('monospace')
          .fontFeature(D.tabularFeature)
          .fontColor(D.muted)

        Flex({ wrap: FlexWrap.Wrap, space: { main: LengthMetrics.vp(6), cross: LengthMetrics.vp(6) } }) {
          StatusPill({ text: protocol(tag.ecosystem).badge, tone: StatusTone.Info })
          if (tag.amsAccessMode) {
            StatusPill({
              text: tag.amsAccessMode,
              tone: tag.amsAccessMode === '878787' ? StatusTone.Safe :
                (tag.amsAccessMode === '8F0787' ? StatusTone.Info : StatusTone.Warning),
              mono: true
            })
          }
          if (tag.ecosystem === Eco.SNAPMAKER_U1 || tag.isReadOnlyStockSignature) {
            StatusPill({ text: $r('app.string.signature'), tone: StatusTone.Warning })
            StatusPill({
              text: $r('app.string.signature_status', tag.signatureStatus ?? 'UNKNOWN'),
              tone: tag.signatureStatus === 'VALID' ? StatusTone.Safe : StatusTone.Danger
            })
          }
        }.width('100%')
      }.width('100%').alignItems(HorizontalAlign.Start)

      Divider().color(D.divider).strokeWidth(0.5)

      Row({ space: 12 }) {
        FilamentSwatch({
          colorsHex: this.matchedVariant(tag)?.colorHexes ?? (tag.colorHexes.length > 0 ? tag.colorHexes : ['9CA3AFFF']),
          colorType: this.matchedVariant(tag)?.colorType ?? (tag.colorHexes.length > 1 ? 'multi' : 'solid'),
          finish: this.matchedVariant(tag)?.finish ?? 'basic',
          alphaValue: this.matchedVariant(tag)?.alpha ?? 255,
          boxSize: 72,
          cornerRadius: D.swatchRadius
        })

        Column({ space: 4 }) {
          Text(this.matchedVariant(tag) ? bilingualTitle(this.matchedVariant(tag)!) :
            (tag.detailedType ?? tag.materialType ?? '—'))
            .fontSize(D.cardTitle)
            .fontWeight(600)
            .fontColor(D.ink)
            .maxLines(2)
            .textOverflow({ overflow: TextOverflow.Ellipsis })

          if (this.hasThermalSpecs(tag)) {
            Flex({ wrap: FlexWrap.Wrap, alignItems: ItemAlign.Center, space: { main: LengthMetrics.vp(6), cross: LengthMetrics.vp(4) } }) {
              if (tag.minHotendC !== undefined && tag.maxHotendC !== undefined && tag.maxHotendC > 0) {
                StatusPill({ text: $r('app.string.hotend', tag.minHotendC, tag.maxHotendC), tone: StatusTone.Neutral })
              }
              if (tag.bedTempC !== undefined && tag.bedTempC > 0) {
                StatusPill({ text: $r('app.string.bed', tag.bedTempC), tone: StatusTone.Neutral })
              }
              if (tag.spoolWeightG !== undefined && tag.spoolWeightG > 0) {
                StatusPill({ text: $r('app.string.weight', tag.spoolWeightG), tone: StatusTone.Neutral })
              }
              if (tag.filamentLengthM !== undefined && tag.filamentLengthM > 0) {
                StatusPill({ text: tag.filamentLengthM + ' m', tone: StatusTone.Neutral })
              }
            }.width('100%')
          }

          if (tag.materialId || tag.variantId || tag.productionDate) {
            Text([tag.materialId, tag.variantId, tag.productionDate].filter((s: string | undefined) => !!s).join(' · '))
              .fontSize(11)
              .fontFamily('monospace')
              .fontFeature(D.tabularFeature)
              .fontColor(D.tertiary)
          }

          if (tag.serialOrTrayId) {
            Text('ID: ' + tag.serialOrTrayId)
              .fontSize(11)
              .fontFamily('monospace')
              .fontFeature(D.tabularFeature)
              .fontColor(D.tertiary)
              .maxLines(1)
              .textOverflow({ overflow: TextOverflow.Ellipsis })
          }
        }.layoutWeight(1).alignItems(HorizontalAlign.Start)
      }.width('100%').alignItems(VerticalAlign.Center)

      if (tag.ecosystem === Eco.OPEN_PRINT_TAG && tag.remainingWeightG !== undefined && tag.spoolWeightG) {
        Divider().color(D.divider).strokeWidth(0.5)
        Column({ space: 6 }) {
          Row() {
            Text($r('app.string.remaining', tag.remainingWeightG))
              .fontSize(13)
              .fontWeight(600)
              .fontColor(D.brandText)
              .fontFeature(D.tabularFeature)
            Blank()
            Text($r('app.string.weight', tag.spoolWeightG))
              .fontSize(12)
              .fontColor(D.muted)
              .fontFeature(D.tabularFeature)
          }.width('100%')
          Progress({ value: tag.remainingWeightG, total: tag.spoolWeightG, type: ProgressType.Linear })
            .width('100%')
            .color(D.brand)
        }.width('100%')
      }
    }
    .width('100%')
    .padding(16)
    .backgroundColor(D.card)
    .borderRadius(D.cardRadius)
    .border({ width: 0.5, color: D.divider })
  }

  @Builder
  sectorGridCard(sectors: string[]) {
    Column({ space: 10 }) {
      Text($r('app.string.inspector_sector_grid'))
        .fontSize(15)
        .fontWeight(600)
        .fontColor(D.ink)
        .width('100%')

      ForEach(this.largeText ? [0, 2, 4, 6, 8, 10, 12, 14] : [0, 4, 8, 12], (rowStart: number) => {
        Row({ space: 6 }) {
          ForEach(this.largeText ? [0, 1] : [0, 1, 2, 3], (col: number) => {
            if (rowStart + col < sectors.length) {
              Column({ space: 2 }) {
                Text('S' + (rowStart + col).toString().padStart(2, '0'))
                  .fontSize(11)
                  .fontWeight(FontWeight.Bold)
                  .fontFamily('monospace')
                  .fontFeature(D.tabularFeature)
                  .fontColor(this.sectorFg(sectors[rowStart + col]))
                Text(sectors[rowStart + col])
                  .fontSize(10)
                  .fontFamily('monospace')
                  .fontFeature(D.tabularFeature)
                  .fontColor(this.sectorFg(sectors[rowStart + col]))
                  .maxLines(2)
              }
              .accessibilityGroup(true).layoutWeight(1)
              .padding({ top: 6, bottom: 6, left: 4, right: 4 })
              .backgroundColor(this.sectorBg(sectors[rowStart + col]))
              .borderRadius(8)
              .alignItems(HorizontalAlign.Center)
            }
          }, (col: number) => (rowStart + col).toString())
        }.width('100%')
      }, (rowStart: number) => rowStart.toString() + '-' + this.largeText + '-' + sectors.join('|'))
    }
    .width('100%')
    .padding(16)
    .backgroundColor(D.card)
    .borderRadius(D.cardRadius)
    .border({ width: 0.5, color: D.divider })
  }

  @Builder
  decodedActionsCard(tag: UnifiedDecodedTag) {
    Column({ space: 10 }) {
      if (this.matchedVariant(tag) && tag.ecosystem !== Eco.SNAPMAKER_U1) {
        Button($r('app.string.inspector_write_same'))
          .width('100%')
          .height(D.touch)
          .fontSize(15)
          .fontWeight(600)
          .fontColor(D.brandOn)
          .backgroundColor(D.brand)
          .borderRadius(D.pill)
          .enabled(!this.busy && !this.locked)
          .onClick(() => {
            const v = this.matchedVariant(tag)
            if (v) this.cloneVariant(v)
          })
      }

      Button($r('app.string.backup'))
        .width('100%')
        .height(D.touch)
        .fontSize(14)
        .fontWeight(600)
        .fontColor(D.brandText)
        .backgroundColor(D.brandTint)
        .borderRadius(D.pill)
        .enabled(!this.busy && !this.locked)
        .onClick(() => this.manage(tag, TagAction.Backup))

      if (tag.ecosystem === Eco.AMS_COMPATIBLE && tag.canRestoreCuid) {
        Button($r('app.string.restore'))
          .width('100%')
          .height(D.touch)
          .fontSize(14)
          .fontWeight(600)
          .fontColor(D.ink)
          .backgroundColor(D.cardElevated)
          .borderRadius(D.pill)
          .border({ width: 0.5, color: D.divider })
          .enabled(!this.busy && !this.locked)
          .onClick(() => this.confirm(tag, TagAction.Restore))
      }

      if (tag.ecosystem === Eco.AMS_COMPATIBLE && tag.canWipeCuid) {
        Button($r('app.string.wipe'))
          .width('100%')
          .height(D.touch)
          .fontSize(14)
          .fontWeight(600)
          .fontColor(D.dangerOn)
          .backgroundColor(D.danger)
          .borderRadius(D.pill)
          .enabled(!this.busy && !this.locked)
          .onClick(() => this.confirm(tag, TagAction.Wipe))
      }
    }
    .width('100%')
  }

  @Builder
  backupsSection() {
    Column({ space: 10 }) {
      sectionHeader($r('app.string.view_backups'))
      if (!this.summaries.length) {
        DetailText({ text: $r('app.string.no_backups') })
      }
      ForEach(this.summaries.slice(0, this.expanded ? this.summaries.length : 5), (row: BackupSummary) => {
        Column({ space: 6 }) {
          Row({ space: 8 }) {
            StatusPill({ text: protocol(row.ecosystem).badge, tone: StatusTone.Info })
            Text('•••• ' + row.suffix).fontFamily('monospace').fontColor(D.ink).fontSize(13).layoutWeight(1)
            Text(this.viewing === row.index ? $r('app.string.close') : $r('app.string.action_view'))
              .fontSize(13).fontColor(D.brandText)
          }.width('100%')
          if (row.time) {
            Text(formatSpoolTime(row.time)).fontColor(D.muted).fontSize(12)
          }
        }.width('100%').padding(10).backgroundColor(D.cardElevated).borderRadius(10)
          .onClick(() => { this.viewing = this.viewing === row.index ? -1 : row.index })
        if (this.viewing === row.index) {
          DetailText({ text: $r('app.string.copy_backup') })
          Text(this.backups[row.index]).fontSize(12).fontFamily('monospace').fontColor(D.ink)
            .copyOption(CopyOptions.LocalDevice).wordBreak(WordBreak.BREAK_ALL).width('100%')
        }
      }, (row: BackupSummary) => row.index + '-' + row.time + '-' + row.suffix)
      if (this.summaries.length > 5) {
        Button(this.expanded ? $r('app.string.close') : $r('app.string.expand_action'))
          .onClick(() => { this.expanded = !this.expanded })
      }
    }.width('100%').padding(14).backgroundColor(D.card).borderRadius(D.cardRadius)
  }

  private readiness(): Resource {
    if (this.hardware === HardwareState.Disabled) return $r('app.string.nfc_off')
    if (this.hardware === HardwareState.NoHardware) return $r('app.string.no_hardware')
    if (this.hardware === HardwareState.NoClassic && protocol(this.ecosystem).chip === TagChipFamily.MIFARE_CLASSIC_1K) {
      return $r('app.string.no_classic')
    }
    return this.hardware === HardwareState.Unknown ? $r('app.string.nfc_unavailable') : $r('app.string.nfc_ready')
  }

  @Builder
  dashboard() {
    if (this.decoded) {
      sectionHeader($r('app.string.inspector_section_details'))
      this.decodedIdentityCard(this.decoded)
      if (protocol(this.decoded.ecosystem).chip === TagChipFamily.MIFARE_CLASSIC_1K &&
        this.decoded.sectorModes && this.decoded.sectorModes.length > 0) {
        this.sectorGridCard(this.decoded.sectorModes)
      }
      this.decodedActionsCard(this.decoded)
    } else {
      Column({ space: 14 }) {
        Text(protocol(this.ecosystem).name).fontColor(D.ink).fontSize(20).fontWeight(700)
        StatusPill({ text: chipLabel(protocol(this.ecosystem).chip), tone: StatusTone.Info })
        Text(this.ecosystem === Eco.SNAPMAKER_U1 ? $r('app.string.signature') :
          this.ecosystem === Eco.AMS_COMPATIBLE || this.ecosystem === Eco.CREALITY_CFS ?
            $r('app.string.inspect_dual') : $r('app.string.inspect_single')).fontColor(D.ink).fontSize(15)
        DetailText({ text: protocol(this.ecosystem).note })
        Divider().color(D.divider)
        Text(this.readiness()).fontColor(D.ink).fontWeight(600).fontSize(15)
        DetailText({ text: $r('app.string.inspect_steps') })
      }.width('100%').alignItems(HorizontalAlign.Start).padding(20).backgroundColor(D.card).borderRadius(D.cardRadius)
    }
  }

  @Computed
  get split(): boolean { return resolvePaneBudget('Inspector', this.layout.metrics, this.netHeight).split }

  build() {
    Row({ space: 16 }) {
      Scroll() {
        Column({ space: 14 }) {
          this.scanHeaderCard()
          if (!this.split) this.dashboard()
          this.backupsSection()
        }.width('100%').padding({ bottom: 16 })
      }.align(Alignment.Top).height('100%').width(resolvePaneBudget('Inspector', this.layout.metrics, this.netHeight).left)
      if (this.split) {
        Scroll() {
          Column({ space: 14 }) { this.dashboard() }.width('100%').padding({ bottom: 16 })
        }.layoutWeight(1).height('100%').align(Alignment.Top)
      }
    }.width('100%').height('100%')
      .padding({
        left: pageHorizontalMargin(this.layout.widthBp, this.layout.winWidthVp) + this.layout.safeLeftVp,
        right: pageHorizontalMargin(this.layout.widthBp, this.layout.winWidthVp) + this.layout.safeRightVp,
        top: 8, bottom: useSideRailTabs(this.layout.metrics) ? this.layout.safeBottomVp : 0
      })
      .onAreaChange((_old: Area, area: Area) => {
        this.netHeight = Number(area.height) - (useSideRailTabs(this.layout.metrics) ? this.layout.safeBottomVp : 0)
      })
  }
}
