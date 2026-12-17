// SPDX-License-Identifier: GPL-3.0-or-later
import { HarmonyDesignTokens as D } from '../theme/HarmonyDesignTokens'
import { WritePhase as Phase, WriteSessionView } from '../app/WriteSession'
import { WriteDraft, AppSettings, FilamentVariant, PrinterEcosystem as Eco, WriteIntents, HardwareState,
  VariantCapacity, UiServices, WriteStatus } from './UiModels'
import { protocol } from './Ecosystems'
import { SpoolHero, ThermalStrip } from './SpoolHero'
import { hardwareLabel } from './NfcHardwareGuardBanner'
import { detail, localizedName, StatusPill, StatusTone } from './Shared'
import { SwatchDot } from './SwatchView'
import { Glyph, StudioGlyph } from './StudioGlyph'
import { hardwareStatus, writeBlock, WriteBlock, capacityPresentation } from './StudioPresentation'
import { MediaChoice } from './MediaChoice'
import { SideSelector, WeightEditor, SessionStage, noticeFor } from './WriteStage'
import { ecosystemMetadata } from '../nfc/PrinterEcosystem'

@ComponentV2
struct ConfigurationGroup {
  @Require @Param settings: AppSettings
  @Require @Param draft: WriteDraft
  @Require @Param intents: WriteIntents
  @Param editable: boolean = false

  @Builder
  line(label: Resource, value: Resource, caution: boolean, run: () => void) {
    Row({ space: 8 }) {
      Text(label).fontSize(D.body).fontColor(D.muted)
      Text(value).fontSize(D.body).fontWeight(FontWeight.Medium).textAlign(TextAlign.End)
        .fontColor(caution ? D.warningText : D.ink).layoutWeight(1)
      if (this.editable) {
        StudioGlyph({ icon: Glyph.Next, diameter: 16, tint: D.muted })
      }
    }.width('100%').padding({ left: 12, right: 12, top: 8, bottom: 8 }).constraintSize({ minHeight: 48 })
      .enabled(this.editable).accessibilityGroup(true).onClick(() => run())
  }

  build() {
    Column() {
      this.line($r('app.string.write_eco'), protocol(this.settings.selectedEcosystemId).name, false,
        () => this.intents.chooseEcosystem())
      if (this.settings.selectedEcosystemId === Eco.AMS_COMPATIBLE) {
        Divider().color(D.divider).margin({ left: 16 })
        this.line($r('app.string.media_label'), this.settings.cuidAccessMode === 'FULL_LOCK_07878F' ?
          $r('app.string.media_legacy') : this.settings.tagType === 'FUID' ? $r('app.string.media_fuid_default') :
            $r('app.string.media_cuid_caution'), this.settings.tagType === 'CUID',
          () => { this.draft.mediaOpen = !this.draft.mediaOpen })
      }
      if (this.editable && this.draft.mediaOpen && this.settings.selectedEcosystemId === Eco.AMS_COMPATIBLE) {
        Column({ space: 8 }) {
          detail($r('app.string.media_future'))
          MediaChoice({ settings: this.settings, change: (next: AppSettings) => this.intents.updateSettings(next) })
        }.padding(12)
      }
      if (this.draft.settingsFailed && this.editable) {
        Text($r('app.string.settings_save_error')).fontColor(D.warningText).fontSize(D.body).padding(8)
        Button($r('app.string.retry')).height(48).fontColor(D.brandText).backgroundColor(D.brandTint)
          .onClick(() => this.intents.updateSettings(this.settings))
      }
    }.width('100%').backgroundColor(D.neutralTint).borderRadius(D.cardRadius)
  }
}

@ComponentV2
struct ActionDock {
  @Require @Param settings: AppSettings
  @Require @Param session: WriteSessionView
  @Require @Param draft: WriteDraft
  @Require @Param intents: WriteIntents
  @Require @Param variantId: string
  @Require @Param block: WriteBlock
  @Require @Param hardware: HardwareState
  @Param manualReady: boolean = false
  @Param narrow: boolean = false

  private reason(): Resource {
    switch (this.block) {
      case 'hardware': return hardwareLabel(this.hardware)
      case 'settings': return $r('app.string.settings_read_error')
      case 'legacy': return $r('app.string.media_legacy')
      case 'catalog': return $r('app.string.catalog_only')
      case 'capacity': return $r('app.string.capacity_unknown')
      case 'single': return $r('app.string.write_choose_single')
      case 'full': return $r('app.string.capacity_full')
      default: return $r('app.string.capacity_read_only')
    }
  }

  @Builder
  primary(label: Resource, allowed: boolean, action: () => void) {
    Button(label).height(48).width('100%').fontSize(D.cardTitle)
      .fontColor(allowed ? D.brandOn : D.disabledInk).backgroundColor(allowed ? D.brand : D.disabledFill)
      .shadow({ radius: 12, offsetY: 4, color: allowed ? '#26006A50' : '#00000000' })
      .enabled(allowed).onClick(() => action())
  }

  @Builder
  secondary(label: Resource, action: () => void) {
    Button(label).height(48).fontSize(D.body).fontColor(D.brandText).backgroundColor(Color.Transparent)
      .enabled(!this.draft.saving && this.session.canEdit).onClick(() => action())
  }

  @Builder
  mainAction() {
    if (this.block === 'none') {
      this.primary(this.draft.count === 2 ? $r('app.string.write_side_action', 1) : $r('app.string.write_tag'),
        this.session.canStartTap && this.session.canEdit && !this.draft.saving, () => this.intents.startWrite())
    } else {
      this.primary(this.draft.saving ? $r('app.string.saving') : $r('app.string.add_ledger'),
        this.manualReady && this.session.canEdit && !this.draft.saving, () => this.intents.saveManual())
    }
  }

  @Builder
  otherAction() {
    if (this.block === 'none') {
      if (this.manualReady) this.secondary($r('app.string.write_manual'), () => this.intents.saveManual())
    } else if (this.block === 'capacity' || (this.block === 'hardware' && this.hardware !== HardwareState.NoClassic)) {
      this.secondary($r('app.string.studio_retry'), () => this.intents.refresh())
    } else if (this.block === 'legacy' || this.block === 'settings') {
      this.secondary($r('app.string.settings'), () => this.intents.openSettings())
    } else {
      this.secondary($r('app.string.studio_other'), () => this.intents.chooseEcosystem())
    }
  }

  build() {
    if (this.session.phase !== Phase.Idle) {
      SessionStage({ session: this.session, draft: this.draft, intents: this.intents, variantId: this.variantId,
        ready: hardwareStatus(this.hardware, this.settings.selectedEcosystemId) === HardwareState.Ready })
    } else {
      Column({ space: 8 }) {
        if (this.draft.manualFailed || !this.manualReady) {
          Text($r('app.string.storage_error')).width('100%').fontSize(D.body).fontColor(D.dangerText)
        }
        if (this.block !== 'none') {
          Row({ space: 8 }) {
            StudioGlyph({ icon: Glyph.Info, tint: D.warningText, diameter: 18 })
            Text(this.reason()).fontSize(D.body).fontColor(D.warningText).layoutWeight(1)
          }.width('100%').padding(10).backgroundColor(D.warningTint).borderRadius(14)
        } else {
          if (this.session.statusNotice && this.session.statusNotice !== WriteStatus.Success) {
            Text(noticeFor(this.session.statusNotice)).fontSize(D.body).fontColor(D.dangerText).width('100%')
          }
          if (this.settings.selectedEcosystemId === Eco.AMS_COMPATIBLE) {
            Text(this.settings.tagType === 'CUID' ? $r('app.string.media_self_test') : $r('app.string.media_fuid_warning'))
              .fontSize(D.body).fontColor(D.warningText).width('100%')
          }
        }
        if (this.narrow) {
          this.mainAction()
          this.otherAction()
        } else {
          Row({ space: 4 }) {
            Column() { this.mainAction() }.layoutWeight(1)
            this.otherAction()
          }.width('100%')
        }
      }.width('100%')
    }
  }
}

@ComponentV2
export struct TapWriteWorkbench {
  @Require @Param variant: FilamentVariant
  @Require @Param settings: AppSettings
  @Require @Param intents: WriteIntents
  @Require @Param session: WriteSessionView
  @Require @Param draft: WriteDraft
  @Param manualReady: boolean = false
  @Param hardware: HardwareState = HardwareState.Unknown
  @Param capacity: VariantCapacity | undefined = undefined
  @Param closest: FilamentVariant | undefined = undefined
  @Param inline: boolean = false
  @Local private slotWidth: number = 320
  @Local private hostHeight: number = 0
  @Local private actionHeight: number = 120
  private scroller: Scroller = new Scroller()

  @Computed
  get narrow(): boolean { return this.slotWidth < 304 || UiServices.appearance.fontScale > 1.15 }

  @Computed
  get shortHost(): boolean { return this.hostHeight > 0 && this.hostHeight - this.actionHeight - 8 < 144 }

  @Computed
  get ams(): boolean { return this.settings.selectedEcosystemId === Eco.AMS_COMPATIBLE }

  @Computed
  get block(): WriteBlock {
    if (this.draft.mediaUnknown && !this.session.isActive) return 'settings'
    return writeBlock(this.settings, this.hardware, this.variant, this.capacity, this.draft.count, this.session.isActive)
  }

  @Monitor('variant')
  onSelection(): void { this.scroller.scrollEdge(Edge.Top) }

  @Monitor('session.phase')
  onPhase(): void {
    if (this.shortHost && this.session.phase !== Phase.Idle) this.scroller.scrollEdge(Edge.Bottom)
  }

  @Builder
  compare(item: FilamentVariant) {
    Column({ space: 4 }) {
      SwatchDot({ hex: item.primaryRgbaHex, diameter: 28, alphaValue: item.alpha })
      Text(localizedName(item)).fontSize(D.body).fontColor(D.ink)
      if (item.filamentCode) {
        Text('#' + item.filamentCode).fontSize(D.micro).fontColor(D.muted)
      }
    }.layoutWeight(1)
  }

  @Builder
  fields() {
    SpoolHero({ variant: this.variant, compact: this.hostHeight < 525, spacious: this.hostHeight >= 680 && this.slotWidth >= 304 })
    ThermalStrip({ variant: this.variant })
    if (!this.draft.mediaUnknown || this.session.isActive) {
      ConfigurationGroup({ settings: this.settings, draft: this.draft, intents: this.intents,
        editable: this.session.phase === Phase.Idle && this.session.canEdit && !this.draft.saving })
    }
    if ((this.ams && this.variant.isWritable) || this.settings.selectedEcosystemId === Eco.CREALITY_CFS) {
      SideSelector({ draft: this.draft, session: this.session, intents: this.intents, narrow: this.narrow })
    }
    if (this.ams && this.session.phase === Phase.Idle) {
      if (this.capacity && this.variant.isWritable && this.block !== 'capacity' &&
        capacityPresentation(this.variant, this.capacity, this.settings.selectedEcosystemId).kind !== 'unknown') {
        Column({ space: 6 }) {
          Row({ space: 8 }) {
            Text($r('app.string.capacity_dual_available', this.capacity.maxNewDualTagSpools)).layoutWeight(1)
              .fontSize(D.body).fontFeature(D.tabularFeature).textAlign(TextAlign.Center)
              .fontColor(this.draft.count === 2 ? D.brandText : D.muted)
            Text($r('app.string.capacity_single_available', this.capacity.maxNewSingleTagSpools)).layoutWeight(1)
              .fontSize(D.body).fontFeature(D.tabularFeature).textAlign(TextAlign.Center)
              .fontColor(this.draft.count === 1 ? D.brandText : D.muted)
          }.width('100%')
          Text($r('app.string.capacity_pool')).fontSize(D.micro).fontColor(D.tertiary)
        }.width('100%')
      }
      if (this.closest && !capacityPresentation(this.variant, this.capacity, this.settings.selectedEcosystemId).allocatable &&
        (this.capacity || !this.variant.isWritable)) {
        Column({ space: 8 }) {
          Row({ space: 12 }) {
            this.compare(this.variant)
            this.compare(this.closest)
          }.width('100%')
          Button($r('app.string.write_nearby')).height(48).fontColor(D.brandText).backgroundColor(D.brandTint)
            .enabled(!this.draft.saving).onClick(() => { if (this.closest) this.intents.closest(this.closest) })
        }.width('100%').padding(12).backgroundColor(D.neutralTint).borderRadius(16)
      }
    } else if (!this.ams && ecosystemMetadata(this.settings.selectedEcosystemId).supportsFreeWrite) {
      WeightEditor({ settings: this.settings, draft: this.draft, session: this.session, intents: this.intents })
    }
  }

  @Builder
  dock(withDivider: boolean = false) {
    Column({ space: withDivider ? 8 : 0 }) {
      if (withDivider) {
        Divider().color(D.divider)
      }
      ActionDock({ settings: this.settings, session: this.session, draft: this.draft, intents: this.intents,
        hardware: this.hardware, variantId: this.variant.id, manualReady: this.manualReady,
        block: this.block, narrow: this.narrow })
    }.width('100%')
      .onAreaChange((_old: Area, area: Area) => { this.actionHeight = Number(area.height) })
  }

  build() {
    Column({ space: 8 }) {
      Scroll(this.scroller) {
        Column({ space: this.hostHeight < 525 ? 6 : D.gap }) {
          this.fields()
          if (this.shortHost) this.dock(false)
        }.width('100%').padding({ bottom: this.hostHeight < 525 ? 0 : 8 }).alignItems(HorizontalAlign.Start)
      }.width('100%').constraintSize({ maxHeight: this.shortHost || !this.hostHeight ? '100%' :
        Math.max(1, this.hostHeight - this.actionHeight - 8) }).align(Alignment.Top).scrollBar(BarState.Off)
      if (!this.shortHost) this.dock(true)
    }.width('100%').height('100%').justifyContent(FlexAlign.Start).onAreaChange((_old: Area, area: Area) => {
      this.slotWidth = Number(area.width)
      this.hostHeight = Number(area.height)
    })
  }
}
