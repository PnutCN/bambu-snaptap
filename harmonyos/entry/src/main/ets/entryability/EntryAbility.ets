// SPDX-License-Identifier: GPL-3.0-or-later
import { UIAbility } from '@kit.AbilityKit'
import type { bundleManager, Want } from '@kit.AbilityKit'
import { display, window } from '@kit.ArkUI'
import { deviceInfo } from '@kit.BasicServicesKit'
import type { BusinessError } from '@kit.BasicServicesKit'
import { nfcController, tag } from '@kit.ConnectivityKit'
import { hilog } from '@kit.PerformanceAnalysisKit'
import { UiServices } from '../components/UiModels'
import { SpoolSnapTapRuntime } from '../app/SpoolSnapTapRuntime'
import {
  classifyHeightBreakpoint,
  classifyWidthBreakpoint,
  defaultWindowLayoutMetrics,
  mapSystemHeightBreakpoint,
  mapSystemWidthBreakpoint
} from '../theme/BreakpointSystem'
import type {
  HeightBreakpointKind,
  WidthBreakpoint,
  WindowLayoutMetrics
} from '../theme/BreakpointSystem'

const DOMAIN: number = 0x0001
const LOG_TAG: string = 'EntryAbility'

export default class EntryAbility extends UIAbility {
  private runtime?: SpoolSnapTapRuntime
  private stageGeneration: number = 0
  private element: bundleManager.ElementName | null = null
  private registered: boolean = false
  private watching: boolean = false
  private foreground: boolean = false
  private mainWindow?: window.Window
  private watchingFold: boolean = false
  private layoutMetrics: WindowLayoutMetrics = defaultWindowLayoutMetrics()

  private readonly onWindowResize = (size: window.Size): void => {
    this.updateWindowMetrics(size.width, size.height)
  }
  private readonly onAvoidAreaChange = (): void => {
    this.syncSafeArea()
    this.publishWindowLayout()
  }
  private readonly onFoldStatusChange = (status: display.FoldStatus): void => {
    this.layoutMetrics.foldStatus = Number(status)
    this.refreshMainWindowMetrics()
  }
  private readonly onFoldDisplayModeChange = (): void => {
    this.refreshMainWindowMetrics()
  }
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
        return
      }
      this.attachWindowMetrics(stage)
    })
  }

  private attachWindowMetrics(stage: window.WindowStage): void {
    try {
      if (typeof stage.getMainWindowSync !== 'function') {
        return
      }
      const win = stage.getMainWindowSync()
      if (!win) {
        return
      }
      this.mainWindow = win
      win.setWindowLayoutFullScreen(true).catch(() => {
        hilog.warn(DOMAIN, LOG_TAG, 'Full-screen immersive layout unavailable')
      })
      this.attachFoldListeners()
      this.refreshMainWindowMetrics()
      win.on('windowSizeChange', this.onWindowResize)
      win.on('avoidAreaChange', this.onAvoidAreaChange)
      UiServices.setStatusBarDarkContent = (darkContent: boolean) => {
        this.applyStatusBarContentColor(darkContent)
      }
    } catch {
      hilog.warn(DOMAIN, LOG_TAG, 'Window breakpoint hooks unavailable')
    }
  }

  private attachFoldListeners(): void {
    if (this.watchingFold) {
      return
    }
    try {
      if (canIUse('SystemCapability.Window.SessionManager') && typeof display.isFoldable === 'function') {
        const foldable = display.isFoldable()
        this.layoutMetrics.isFoldable = foldable
        if (foldable) {
          this.layoutMetrics.foldStatus = Number(display.getFoldStatus())
          display.on('foldStatusChange', this.onFoldStatusChange)
          display.on('foldDisplayModeChange', this.onFoldDisplayModeChange)
          this.watchingFold = true
        }
      }
    } catch {
      hilog.warn(DOMAIN, LOG_TAG, 'Foldable display hooks unavailable')
    }
  }

  private detachWindowMetrics(): void {
    UiServices.setStatusBarDarkContent = undefined
    if (this.watchingFold) {
      this.watchingFold = false
      try {
        display.off('foldStatusChange', this.onFoldStatusChange)
        display.off('foldDisplayModeChange', this.onFoldDisplayModeChange)
      } catch {
        hilog.warn(DOMAIN, LOG_TAG, 'Fold listener cleanup failed')
      }
    }
    const win = this.mainWindow
    this.mainWindow = undefined
    if (!win) {
      return
    }
    try {
      win.off('windowSizeChange', this.onWindowResize)
      win.off('avoidAreaChange', this.onAvoidAreaChange)
    } catch {
      hilog.warn(DOMAIN, LOG_TAG, 'Window listener cleanup failed')
    }
  }

  private refreshMainWindowMetrics(): void {
    const win = this.mainWindow
    if (!win) {
      return
    }
    try {
      const rect = win.getWindowProperties().windowRect
      this.updateWindowMetrics(rect.width, rect.height)
    } catch {
      hilog.warn(DOMAIN, LOG_TAG, 'Window metrics refresh failed')
    }
  }

  private pxToVp(px: number): number {
    try {
      if (this.mainWindow) {
        return Math.round(this.mainWindow.getUIContext().px2vp(px))
      }
    } catch {
      // Fallback below if UIContext is not yet attached.
    }
    return Math.round(px / 3)
  }

  private resolveWidthBreakpoint(widthVp: number): WidthBreakpoint {
    if (deviceInfo.sdkApiVersion >= 13 && this.mainWindow) {
      try {
        const uiContext = this.mainWindow.getUIContext()
        return mapSystemWidthBreakpoint(Number(uiContext.getWindowWidthBreakpoint()), widthVp)
      } catch {
        // Fallback to pure width classification below.
      }
    }
    return classifyWidthBreakpoint(widthVp)
  }

  private resolveHeightBreakpoint(widthVp: number, heightVp: number): HeightBreakpointKind {
    if (deviceInfo.sdkApiVersion >= 13 && this.mainWindow) {
      try {
        const uiContext = this.mainWindow.getUIContext()
        return mapSystemHeightBreakpoint(Number(uiContext.getWindowHeightBreakpoint()), widthVp, heightVp)
      } catch {
        // Fallback to aspect-ratio classification below.
      }
    }
    return classifyHeightBreakpoint(widthVp, heightVp)
  }

  private updateWindowMetrics(widthPx: number, heightPx: number): void {
    if (widthPx <= 0 || heightPx <= 0) {
      return
    }
    const widthVp = this.pxToVp(widthPx)
    const heightVp = this.pxToVp(heightPx)
    this.layoutMetrics.widthBp = this.resolveWidthBreakpoint(widthVp)
    this.layoutMetrics.heightBp = this.resolveHeightBreakpoint(widthVp, heightVp)
    this.layoutMetrics.winWidthVp = widthVp
    this.layoutMetrics.winHeightVp = heightVp
    this.layoutMetrics.isLandscape = widthVp > heightVp
    this.syncSafeArea()
    this.publishWindowLayout()
  }

  private syncSafeArea(): void {
    const win = this.mainWindow
    if (!win) {
      return
    }
    try {
      const sysArea = win.getWindowAvoidArea(window.AvoidAreaType.TYPE_SYSTEM)
      const cutArea = win.getWindowAvoidArea(window.AvoidAreaType.TYPE_CUTOUT)
      const navArea = win.getWindowAvoidArea(window.AvoidAreaType.TYPE_NAVIGATION_INDICATOR)
      const topPx = Math.max(sysArea.topRect.height, cutArea.topRect.height)
      const bottomPx = Math.max(navArea.bottomRect.height, sysArea.bottomRect.height)
      this.layoutMetrics.safeTopVp = Math.max(0, this.pxToVp(topPx))
      this.layoutMetrics.safeBottomVp = Math.max(0, this.pxToVp(bottomPx))
    } catch {
      hilog.warn(DOMAIN, LOG_TAG, 'Avoid area unavailable')
    }
  }

  private publishWindowLayout(): void {
    const snapshot: WindowLayoutMetrics = {
      widthBp: this.layoutMetrics.widthBp,
      heightBp: this.layoutMetrics.heightBp,
      winWidthVp: this.layoutMetrics.winWidthVp,
      winHeightVp: this.layoutMetrics.winHeightVp,
      isLandscape: this.layoutMetrics.isLandscape,
      isFoldable: this.layoutMetrics.isFoldable,
      foldStatus: this.layoutMetrics.foldStatus,
      safeTopVp: this.layoutMetrics.safeTopVp,
      safeBottomVp: this.layoutMetrics.safeBottomVp
    }
    UiServices.windowLayout = snapshot
    UiServices.onWindowLayoutChanged?.(snapshot)
  }

  private applyStatusBarContentColor(darkContent: boolean): void {
    const win = this.mainWindow
    if (!win) {
      return
    }
    const isDarkTheme = this.context.config?.colorMode === 0
    const contentColor = darkContent && !isDarkTheme ? '#182431' : '#FFFFFF'
    win.setWindowSystemBarProperties({
      statusBarColor: '#00000000',
      statusBarContentColor: contentColor,
      navigationBarColor: '#00000000'
    }).catch(() => {
      hilog.warn(DOMAIN, LOG_TAG, 'Status bar property update failed')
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
    this.detachWindowMetrics()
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
