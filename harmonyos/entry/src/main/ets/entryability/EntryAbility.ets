// SPDX-License-Identifier: GPL-3.0-or-later
import { UIAbility } from '@kit.AbilityKit'
import type { bundleManager, Want } from '@kit.AbilityKit'
import type { window } from '@kit.ArkUI'
import type { BusinessError } from '@kit.BasicServicesKit'
import { nfcController, tag } from '@kit.ConnectivityKit'
import { hilog } from '@kit.PerformanceAnalysisKit'
import { UiServices } from '../components/UiModels'
import { SpoolSnapTapRuntime } from '../app/SpoolSnapTapRuntime'

const DOMAIN: number = 0x0001
const LOG_TAG: string = 'EntryAbility'

export default class EntryAbility extends UIAbility {
  private runtime?: SpoolSnapTapRuntime
  private stageGeneration: number = 0
  private element: bundleManager.ElementName | null = null
  private registered: boolean = false
  private watching: boolean = false
  private foreground: boolean = false
  private readonly onNfcState = (state: nfcController.NfcState): void => {
    if (!this.foreground) return
    if (state !== nfcController.NfcState.STATE_ON) {
      this.stopReader()
      this.runtime?.readerUnavailable('NFC off')
    }
    UiServices.hardwareChanged?.()
  }
  private generation: number = 0

  onCreate(want: Want): void {
    this.element = {
      bundleName: want.bundleName || this.context.abilityInfo.bundleName,
      abilityName: want.abilityName || this.context.abilityInfo.name,
      moduleName: want.moduleName || this.context.abilityInfo.moduleName
    }
  }

  onWindowStageCreate(stage: window.WindowStage): void {
    const current = ++this.stageGeneration
    this.start(stage, current)
  }

  private async start(stage: window.WindowStage, current: number): Promise<void> {
    try {
      const runtime = await SpoolSnapTapRuntime.open(this.context)
      if (this.stageGeneration !== current) return
      this.runtime = runtime
      runtime.bind()
      runtime.setReader((enabled: boolean) => {
        if (enabled) this.startReader()
        else this.stopReader()
      })
    } catch {
      hilog.error(DOMAIN, LOG_TAG, 'Cannot open offline catalog or local storage')
    }
    if (this.stageGeneration !== current) return
    stage.loadContent('pages/Index', (error: BusinessError) => {
      if (error && error.code) {
        hilog.error(DOMAIN, LOG_TAG, 'loadContent failed: %{public}d', error.code)
      }
    })
  }

  onForeground(): void {
    this.foreground = true
    if (!this.watching) {
      try {
        nfcController.on('nfcStateChange', this.onNfcState)
        this.watching = true
      } catch {
        hilog.warn(DOMAIN, LOG_TAG, 'NFC state monitoring unavailable')
      }
    }
    UiServices.hardwareChanged?.()
  }

  // Register only during a user-initiated operation. Never retain TagInfo in global storage.
  private startReader(): void {
    if (this.registered) return
    try {
      if (!this.foreground || !this.element || !nfcController.isNfcOpen()) {
        this.runtime?.readerUnavailable('NFC unavailable')
        return
      }
      const current = ++this.generation
      tag.on('readerMode', this.element, [tag.NFC_A, tag.NFC_V], (error: BusinessError, info: tag.TagInfo) => {
        if (current !== this.generation || !this.registered) {
          return
        }
        if (error && error.code) {
          this.runtime?.readerUnavailable('Reader dispatch failed')
          hilog.warn(DOMAIN, LOG_TAG, 'Tag dispatch failed: %{public}d', error.code)
          return
        }
        this.runtime?.onTagDiscovered(info)
      })
      this.registered = true
    } catch (error) {
      this.runtime?.readerUnavailable('Registration failed')
      hilog.warn(DOMAIN, LOG_TAG, 'Reader unavailable: %{public}d', (error as BusinessError).code)
    }
  }

  onBackground(): void {
    this.foreground = false
    if (this.watching) {
      this.watching = false
      try {
        nfcController.off('nfcStateChange', this.onNfcState)
      } catch {
        hilog.warn(DOMAIN, LOG_TAG, 'NFC monitor cleanup failed')
      }
    }
    this.runtime?.cancel()
    this.stopReader()
  }

  onWindowStageDestroy(): void {
    this.stageGeneration++
    this.onBackground()
    this.runtime?.unbind()
    this.runtime = undefined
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
