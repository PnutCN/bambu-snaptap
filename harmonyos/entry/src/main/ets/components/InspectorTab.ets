// SPDX-License-Identifier: GPL-3.0-or-later
import { HarmonyDesignTokens as D } from '../theme/HarmonyDesignTokens'
import { AppSettings, PrinterEcosystem as Eco, TagAction, UiServices, UnifiedDecodedTag, WriteStatus } from './UiModels'
import { badge, detail, dots } from './Shared'
import { protocol } from './Ecosystems'

@Component
export struct InspectorTab {
  @Link settings: AppSettings
  @Prop @Watch('invalidate') active: boolean = false
  @Prop @Watch('invalidate') ecosystem: Eco = Eco.AMS_COMPATIBLE
  choose: () => void = () => {}
  refresh: () => void = () => {}
  @State private decoded?: UnifiedDecodedTag = undefined
  @State private notice: Resource = $r('app.string.inspect_hint')
  @State private busy: boolean = false
  @State private pulse: boolean = false
  @State private backups: string[] = []
  @State private viewing: boolean = false
  private generation: number = 0

  private invalidate(): void {
    this.generation++
    this.viewing = false
    this.backups = []
    if (this.busy) {
      UiServices.actions?.cancel()
    }
    this.busy = false
    this.decoded = undefined
    this.notice = $r('app.string.inspect_hint')
  }

  aboutToDisappear(): void {
    this.invalidate()
  }

  private async inspect(): Promise<void> {
    const port = UiServices.actions
    if (!port) {
      this.notice = $r('app.string.nfc_unavailable')
      return
    }
    const token = ++this.generation
    this.busy = true
    this.decoded = undefined
    this.notice = $r('app.string.hold_tag')
    try {
      const tag = await port.inspect(this.ecosystem)
      if (token === this.generation) {
        this.decoded = tag?.ecosystem === this.ecosystem ? tag : undefined
        this.notice = this.decoded ? $r('app.string.inspected') :
          port.readerError() === 'NoClassic' ? $r('app.string.no_classic') :
            port.readerError() === 'Timeout' ? $r('app.string.reader_timeout') :
              port.readerError() ? $r('app.string.nfc_unavailable') : $r('app.string.wrong_chip')
      }
    } catch {
      if (token === this.generation) {
        this.notice = $r('app.string.operation_failed')
      }
    } finally {
      if (token === this.generation) {
        this.busy = false
      }
    }
  }

  private async manage(tag: UnifiedDecodedTag, action: TagAction): Promise<void> {
    const port = UiServices.actions
    if (!port || this.busy || this.decoded?.uidHex !== tag.uidHex || tag.ecosystem !== this.ecosystem) {
      return
    }
    if (action !== TagAction.Backup && (tag.ecosystem !== Eco.AMS_COMPATIBLE ||
      !(action === TagAction.Wipe ? tag.canWipeCuid : tag.canRestoreCuid))) {
      return
    }
    const token = ++this.generation
    this.busy = true
    this.notice = action === TagAction.Backup ? $r('app.string.saving') : $r('app.string.retap')
    try {
      const result = await port.manage(action, tag, this.settings)
      if (token === this.generation) {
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
      }
    } finally {
      if (token === this.generation) {
        this.busy = false
      }
    }
  }

  private async loadBackups(): Promise<void> {
    const token = this.generation
    try {
      const saved = await UiServices.actions?.listBackups() ?? []
      if (this.generation !== token) return
      this.backups = saved
      this.viewing = true
    } catch {
      this.notice = $r('app.string.storage_error')
    }
  }

  private confirm(tag: UnifiedDecodedTag, action: TagAction): void {
    AlertDialog.show({
      title: action === TagAction.Wipe ? $r('app.string.wipe') : $r('app.string.restore'),
      message: $r('app.string.confirm_recovery', tag.uidHex.slice(-4)),
      primaryButton: { value: $r('app.string.cancel'), action: () => {} },
      secondaryButton: { value: $r('app.string.confirm'), fontColor: D.danger, action: () => this.manage(tag, action) }
    })
  }

  @Builder
  card(tag: UnifiedDecodedTag) {
    Column({ space: D.gap }) {
      badge(protocol(tag.ecosystem).badge)
      Text(tag.detailedType ?? tag.materialType ?? '—').fontSize(D.title).fontColor(D.ink)
      dots(tag.colorHexes)
      detail(tag.techLabel + ' · …' + tag.uidHex.slice(-4))
      if (tag.minHotendC !== undefined && tag.maxHotendC !== undefined) {
        detail($r('app.string.hotend', tag.minHotendC, tag.maxHotendC))
      }
      if (tag.bedTempC !== undefined) {
        detail($r('app.string.bed', tag.bedTempC))
      }
      if (tag.spoolWeightG !== undefined) {
        detail($r('app.string.weight', tag.spoolWeightG))
      }
      if (tag.ecosystem === Eco.OPEN_PRINT_TAG && tag.remainingWeightG !== undefined && tag.spoolWeightG) {
        detail($r('app.string.remaining', tag.remainingWeightG))
        Progress({ value: tag.remainingWeightG, total: tag.spoolWeightG, type: ProgressType.Linear })
          .width('100%').color(D.safe)
      }
      if (tag.ecosystem === Eco.SNAPMAKER_U1 || tag.isReadOnlyStockSignature) {
        badge($r('app.string.signature'))
        Text($r('app.string.signature_status', tag.signatureStatus ?? 'UNKNOWN'))
          .fontColor(tag.signatureStatus === 'VALID' ? D.safe : D.danger)
      }
      Button($r('app.string.backup')).width('100%').height(D.touch).backgroundColor(D.tint).fontColor(D.accent)
        .enabled(!this.busy).onClick(() => this.manage(tag, TagAction.Backup))
      if (tag.ecosystem === Eco.AMS_COMPATIBLE && tag.canRestoreCuid) {
        Button($r('app.string.restore')).height(D.touch).width('100%').enabled(!this.busy)
          .onClick(() => this.confirm(tag, TagAction.Restore))
      }
      if (tag.ecosystem === Eco.AMS_COMPATIBLE && tag.canWipeCuid) {
        Button($r('app.string.wipe')).height(D.touch).width('100%').backgroundColor(D.danger).enabled(!this.busy)
          .onClick(() => this.confirm(tag, TagAction.Wipe))
      }
    }.padding(D.inset).backgroundColor(D.card).borderRadius(D.cardRadius).alignItems(HorizontalAlign.Start).width('100%')
  }

  build() {
    Scroll() {
      Column({ space: D.inset }) {
        Button(protocol(this.ecosystem).name).height(D.touch).backgroundColor(D.tint).fontColor(D.accent)
          .onClick(this.choose)
        Stack() {
          Circle().width(112).height(112).fill(D.tint).scale({ x: this.pulse ? 1 : 0.66, y: this.pulse ? 1 : 0.66 })
            .opacity(this.pulse ? 0.3 : 1)
            .animation({ duration: 1300, iterations: -1, playMode: PlayMode.Alternate, curve: Curve.EaseInOut })
            .onAppear(() => this.pulse = true)
          Text('NFC').fontWeight(FontWeight.Bold).fontSize(D.title).fontColor(D.accent)
        }
        Text(this.notice).textAlign(TextAlign.Center).fontColor(D.muted)
        Button(this.busy ? $r('app.string.cancel') : $r('app.string.inspect')).height(D.touch).width('100%')
          .backgroundColor(D.blue).onClick(() => {
            if (this.busy) {
              this.invalidate()
            } else {
              this.inspect()
            }
          })
        if (this.decoded) {
          this.card(this.decoded)
        }
        Button(this.viewing ? $r('app.string.close') : $r('app.string.view_backups'))
          .height(D.touch).enabled(!this.busy).onClick(() => {
            if (this.viewing) {
              this.viewing = false
              this.backups = []
            } else {
              this.loadBackups()
            }
          })
        if (this.viewing) {
          detail(this.backups.length ? $r('app.string.copy_backup') : $r('app.string.no_backups'))
          ForEach(this.backups, (snapshot: string) => {
            Text(snapshot).fontSize(D.caption).fontColor(D.ink).copyOption(CopyOptions.LocalDevice)
              .wordBreak(WordBreak.BREAK_ALL).padding(D.gap).backgroundColor(D.card).borderRadius(D.cardRadius)
          }, (snapshot: string, index: number) => index + '-' + snapshot.length + '-' + snapshot.slice(0, 110))
        }
      }.width('100%').padding(D.inset)
    }.height('100%').width('100%').align(Alignment.Top)
  }
}
