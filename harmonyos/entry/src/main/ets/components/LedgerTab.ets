// SPDX-License-Identifier: GPL-3.0-or-later
import { HarmonyDesignTokens as D } from '../theme/HarmonyDesignTokens'
import { SpoolRecord } from './UiModels'
import { materials, Protocol, protocol, protocols } from './Ecosystems'
import { badge, detail, dots, Filters } from './Shared'

@Component
export struct LedgerTab {
  empty: (record: SpoolRecord) => void = () => {}
  @Link records: SpoolRecord[]
  @State private ecosystem: string = ''
  @State private material: string = ''
  private badges: string[] = [''].concat(protocols.map((p: Protocol) => p.badge))

  private filtered(): SpoolRecord[] {
    return this.records.filter((r: SpoolRecord) =>
      (!this.ecosystem || protocol(r.protocolId).badge === this.ecosystem) &&
      (!this.material || r.category === this.material))
  }

  build() {
    Column({ space: D.gap }) {
      Filters({ options: this.badges, selected: this.ecosystem, choose: (key: string) => this.ecosystem = key })
      Filters({ options: materials, selected: this.material, choose: (key: string) => this.material = key })
      if (!this.filtered().length) {
        detail(this.records.length ? $r('app.string.no_results') : $r('app.string.empty_ledger'))
      }
      List({ space: D.gap }) {
        ForEach(this.filtered(), (record: SpoolRecord) => {
          ListItem() {
            Column({ space: 8 }) {
              Row({ space: 8 }) {
                dots([record.colorHex])
                Text(record.material).layoutWeight(1).fontColor(D.ink).fontWeight(FontWeight.Medium)
                badge(protocol(record.protocolId).badge)
              }.width('100%')
              detail(record.variantId)
              badge(record.status === 'ACTIVE' ? $r('app.string.active_spool') : $r('app.string.empty_spool'))
              if (record.pendingUids) {
                Text($r('app.string.pending_tag', record.pendingUids)).fontColor(D.danger).fontSize(D.caption)
              } else if (record.status === 'ACTIVE') {
                Button($r('app.string.mark_empty')).height(D.touch).backgroundColor(D.tint).fontColor(D.accent)
                  .onClick(() => {
                    AlertDialog.show({
                      title: $r('app.string.mark_empty'), message: $r('app.string.confirm_empty'),
                      primaryButton: { value: $r('app.string.cancel'), action: () => {} },
                      secondaryButton: { value: $r('app.string.confirm'), action: () => this.empty(record) }
                    })
                  })
              }
              Row() {
                Text($r('app.string.tag_count', record.tagCount)).fontColor(D.muted).fontSize(D.caption)
                Blank()
                Text(record.remainingWeightG === undefined ? $r('app.string.weight', record.spoolWeightG) :
                  $r('app.string.remaining', record.remainingWeightG)).fontColor(D.ink).fontSize(D.caption)
              }.width('100%')
              if (record.remainingWeightG !== undefined && record.spoolWeightG > 0) {
                Progress({ value: record.remainingWeightG, total: record.spoolWeightG, type: ProgressType.Linear })
                  .width('100%').color(D.safe)
              }
            }.width('100%').backgroundColor(D.card).borderRadius(D.cardRadius).padding(D.inset)
          }
        }, (r: SpoolRecord) => r.spoolId + '-' + r.status + '-' + r.pendingUids + '-' + r.remainingWeightG + '-' + r.tagCount)
      }.width('100%').layoutWeight(1)
    }.width('100%').height('100%').padding(D.inset)
  }
}
