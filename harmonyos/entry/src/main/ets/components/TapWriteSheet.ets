// SPDX-License-Identifier: GPL-3.0-or-later
import { HarmonyDesignTokens as D } from '../theme/HarmonyDesignTokens'
import { AppSettings, defaults, mediaLabel, FilamentVariant, PrinterEcosystem as Eco, UiServices, WriteStatus } from './UiModels'
import { playConfirmation, SliderFeedback } from './WriteFeedback'
import { protocol } from './Ecosystems'
import { badge, detail, dots, localizedName, SheetPanel } from './Shared'

@Component
export struct TapWriteSheet {
  @Require @Prop variant: FilamentVariant
  settings: AppSettings = defaults()
  close: () => void = () => {}
  refresh: () => void = () => {}
  save: (weight: number, remaining: number) => Promise<boolean> = async () => false
  @State private count: number = 1
  @State private weight: number = 1000
  @State private remaining: number = 1000
  @State private completed: number = 0
  @State private busy: boolean = false
  @State private stopped: boolean = false
  @State private overwriteUid: string = ''
  @State private resuming: boolean = false
  @State private saving: boolean = false
  @State private notice: Resource = $r('app.string.write_prompt')
  private firstUid?: string
  private disposed: boolean = false

  aboutToAppear(): void {
    this.weight = this.variant.defaultWeightG
    this.remaining = this.weight
  }

  aboutToDisappear(): void {
    this.disposed = true
    UiServices.actions?.cancel()
  }

  private confirmOverwrite(): void {
    const uid = this.overwriteUid
    AlertDialog.show({
      title: $r('app.string.overwrite'),
      message: $r('app.string.confirm_overwrite', uid.slice(-4)),
      primaryButton: { value: $r('app.string.cancel'), action: () => {} },
      secondaryButton: { value: $r('app.string.confirm'), fontColor: D.danger, action: () => this.migrate(uid) }
    })
  }

  private async migrate(confirmedUid?: string): Promise<void> {
    const port = UiServices.actions
    const eco = this.settings.selectedEcosystemId
    if (!port) {
      this.notice = $r('app.string.nfc_unavailable')
      return
    }
    if (this.disposed || this.busy || this.stopped || this.completed >= this.count || eco === Eco.SNAPMAKER_U1 ||
      (eco === Eco.AMS_COMPATIBLE && !this.variant.isWritable)) {
      return
    }
    this.busy = true
    this.notice = $r('app.string.hold_tag')
    try {
      const result = await port.write({
        confirmedUid: confirmedUid, settings: this.settings, variant: this.variant, dualTagCount: this.count,
        tagIndex: this.completed + 1, previousUid: this.firstUid, customWeightG: this.weight,
        remainingWeightG: eco === Eco.OPEN_PRINT_TAG ? this.remaining : undefined
      })
      if (this.disposed) {
        return
      }
      this.overwriteUid = ''
      if (result.status === WriteStatus.RequiresOverwriteConfirmation && result.uidHex) {
        this.overwriteUid = result.uidHex
        this.notice = $r('app.string.nonblank')
      } else if (result.status === WriteStatus.LeakyCuidStopped || result.status === WriteStatus.SelfTestInconclusive ||
        result.status === WriteStatus.WrittenLedgerFailed) {
        this.stopped = true
        this.notice = result.status === WriteStatus.LeakyCuidStopped ? $r('app.string.leaky_cuid') :
          result.status === WriteStatus.SelfTestInconclusive ? $r('app.string.self_test_failed') : $r('app.string.written_ledger_failed')
        this.refresh()
      } else if (result.status === WriteStatus.ReaderUnavailable) {
        this.notice = result.detail === 'NoClassic' ? $r('app.string.no_classic') :
          result.detail === 'Timeout' ? $r('app.string.reader_timeout') : $r('app.string.nfc_unavailable')
      } else if (result.status === WriteStatus.Success && result.uidHex && result.uidHex !== this.firstUid) {
        this.resuming = false
        this.completed++
        if (this.settings.soundEnabled) playConfirmation().catch(() => {})
        this.firstUid = result.uidHex
        this.notice = this.completed === this.count ? $r('app.string.verified') : $r('app.string.second_tag')
        this.refresh()
      } else if (result.status === 'PendingReTapFinish' || result.status === 'TearInterrupted') {
        this.resuming = true
        this.notice = $r('app.string.retap')
      } else if (result.status === WriteStatus.UnsupportedChip) {
        this.notice = $r('app.string.wrong_chip')
      } else {
        this.notice = $r('app.string.operation_failed')
      }
    } catch {
      this.notice = $r('app.string.operation_failed')
    } finally {
      this.busy = false
    }
  }

  private editable(): boolean {
    return !this.stopped && !this.busy && !this.resuming && !this.overwriteUid && !this.saving && this.completed === 0
  }

  @Builder
  weights() {
    if (this.settings.selectedEcosystemId === Eco.QIDI_BOX || this.settings.selectedEcosystemId === Eco.OPEN_SPOOL) {
      detail($r('app.string.ledger_weight_only'))
    }
    Text($r('app.string.weight', this.weight)).fontColor(D.ink)
    Slider({ min: 50, max: 5000, step: 10, value: this.weight }).height(D.touch)
      .attributeModifier(new SliderFeedback(this.settings.hapticsEnabled))
      .enabled(this.editable()).onChange((value: number) => {
        this.remaining = this.remaining === this.weight ? value : Math.min(value, this.remaining)
        this.weight = value
      })
    if (this.settings.selectedEcosystemId === Eco.OPEN_PRINT_TAG) {
      Text($r('app.string.remaining', this.remaining)).fontColor(D.ink)
      Slider({ min: 0, max: this.weight, step: 1, value: this.remaining }).height(D.touch)
        .attributeModifier(new SliderFeedback(this.settings.hapticsEnabled))
        .enabled(this.editable()).onChange((value: number) => this.remaining = value)
    }
  }

  @Builder
  sides() {
    Row({ space: D.gap }) {
      ForEach([1, 2], (n: number) => {
        Button(n === 1 ? $r('app.string.one_tag') : $r('app.string.two_tags'))
          .height(D.touch).layoutWeight(1).backgroundColor(n === this.count ? D.blue : D.tint)
          .fontColor(n === this.count ? Color.White : D.accent).enabled(this.editable())
          .onClick(() => this.count = n)
      }, (n: number) => n.toString())
    }.width('100%')
  }

  build() {
    SheetPanel({ title: $r('app.string.manage_spool'), close: this.close }) {
      Column({ space: D.gap }) {
        badge(protocol(this.settings.selectedEcosystemId).name)
        dots(this.variant.colorHexes)
        Text(this.variant.material + ' · ' + localizedName(this.variant)).fontColor(D.ink).fontSize(D.body)
        detail(protocol(this.settings.selectedEcosystemId).note)
        if (this.settings.selectedEcosystemId === Eco.AMS_COMPATIBLE) {
          badge(mediaLabel(this.settings))
          if (this.variant.isWritable) {
            this.sides()
            detail($r('app.string.ams_warning'))
          } else {
            detail($r('app.string.catalog_only'))
          }
        } else if (this.settings.selectedEcosystemId !== Eco.SNAPMAKER_U1) {
          if (this.settings.selectedEcosystemId === Eco.CREALITY_CFS) {
            this.sides()
          }
          this.weights()
        }
      }.width('100%').alignItems(HorizontalAlign.Start).padding(D.inset).borderRadius(D.cardRadius).backgroundColor(D.card)
      Button($r('app.string.add_ledger')).width('100%').height(D.touch).backgroundColor(D.blue)
        .enabled(this.editable()).onClick(async () => {
          this.saving = true
          if (await this.save(this.weight, this.remaining)) {
            this.close()
          }
          this.saving = false
        })
      if (this.settings.selectedEcosystemId !== Eco.SNAPMAKER_U1 &&
        (this.settings.selectedEcosystemId !== Eco.AMS_COMPATIBLE || this.variant.isWritable)) {
        if (this.stopped) {
          Text(this.notice).fontColor(D.danger).fontWeight(FontWeight.Bold)
        } else if (this.overwriteUid) {
          Text(this.notice).fontColor(D.danger)
          Button($r('app.string.overwrite')).height(D.touch).width('100%').backgroundColor(D.danger)
            .enabled(!this.busy).onClick(() => this.confirmOverwrite())
        } else {
          Button(this.settings.selectedEcosystemId === Eco.AMS_COMPATIBLE || this.count > 1 ?
            $r('app.string.migrate', Math.min(this.completed + 1, this.count), this.count) : $r('app.string.sync_tag'))
            .width('100%').height(D.touch).backgroundColor(D.tint).fontColor(D.accent)
            .enabled(!this.saving && !this.busy && this.completed < this.count).onClick(() => this.migrate())
          detail(this.notice)
        }
      }
    }
  }
}
