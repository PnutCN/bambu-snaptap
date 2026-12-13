// SPDX-License-Identifier: GPL-3.0-or-later
import { UIAbility } from '@kit.AbilityKit'
import type { bundleManager, Want } from '@kit.AbilityKit'
import type { window } from '@kit.ArkUI'
import type { BusinessError } from '@kit.BasicServicesKit'
import { nfcController, tag } from '@kit.ConnectivityKit'
import { hilog } from '@kit.PerformanceAnalysisKit'

const DOMAIN: number = 0x0001
const LOG_TAG: string = 'EntryAbility'

export type TagInfoListener = (info: tag.TagInfo) => void
let listener: TagInfoListener | null = null

export function setTagInfoListener(sink: TagInfoListener | null): void {
  listener = sink
}

export default class EntryAbility extends UIAbility {
  private element: bundleManager.ElementName | null = null
  private registered: boolean = false
  private generation: number = 0

  onCreate(want: Want): void {
    this.element = {
      bundleName: want.bundleName || this.context.abilityInfo.bundleName,
      abilityName: want.abilityName || this.context.abilityInfo.name,
      moduleName: want.moduleName || this.context.abilityInfo.moduleName
    }
  }

  onWindowStageCreate(stage: window.WindowStage): void {
    stage.loadContent('pages/Index', (error: BusinessError) => {
      if (error && error.code) {
        hilog.error(DOMAIN, LOG_TAG, 'loadContent failed: %{public}d', error.code)
      }
    })
  }

  onForeground(): void {
    if (this.registered || !this.element) {
      return
    }
    try {
      if (!nfcController.isNfcOpen()) {
        return
      }
      const current = ++this.generation
      tag.on('readerMode', this.element, [tag.NFC_A, tag.NFC_V], (error: BusinessError, info: tag.TagInfo) => {
        if (current !== this.generation || !this.registered) {
          return
        }
        if (error && error.code) {
          hilog.warn(DOMAIN, LOG_TAG, 'Tag dispatch failed: %{public}d', error.code)
          return
        }
        AppStorage.setOrCreate('latestTagInfo', info)
        if (listener) {
          listener(info)
        }
      })
      this.registered = true
    } catch (error) {
      hilog.warn(DOMAIN, LOG_TAG, 'Reader unavailable: %{public}d', (error as BusinessError).code)
    }
  }

  onBackground(): void {
    this.stopReader()
  }

  onWindowStageDestroy(): void {
    this.stopReader()
    setTagInfoListener(null)
  }

  private stopReader(): void {
    if (!this.registered || !this.element) {
      return
    }
    this.registered = false
    this.generation++
    try {
      tag.off('readerMode', this.element)
    } catch (error) {
      hilog.warn(DOMAIN, LOG_TAG, 'Reader cleanup failed: %{public}d', (error as BusinessError).code)
    }
  }
}
