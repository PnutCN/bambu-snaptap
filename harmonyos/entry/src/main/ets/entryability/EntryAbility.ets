// SPDX-License-Identifier: GPL-3.0-or-later
import { ConfigurationConstant, UIAbility } from '@kit.AbilityKit'
import type { bundleManager, Configuration, Want } from '@kit.AbilityKit'
import { display, window } from '@kit.ArkUI'
import { deviceInfo } from '@kit.BasicServicesKit'
import type { BusinessError } from '@kit.BasicServicesKit'
import { nfcController, tag } from '@kit.ConnectivityKit'
import { hilog } from '@kit.PerformanceAnalysisKit'
import { UiServices } from '../components/UiModels'
import type { TapPermit } from '../app/WriteSession'
import { SpoolSnapTapRuntime } from '../app/SpoolSnapTapRuntime'
import {
  classifyHeightBreakpoint,
  classifyWidthBreakpoint,
  defaultWindowLayoutMetrics,
  mapSystemHeightBreakpoint,
  mapSystemWidthBreakpoint,
  resolveHoverLayout
} from '../theme/BreakpointSystem'
import type {
  LayoutRect,
  CreaseGeometry,
  HeightBreakpointKind,
  WidthBreakpoint,
  WindowLayoutMetrics
} from '../theme/BreakpointSystem'

let revision: number = 0
const DOMAIN: number = 0x0001
const LOG_TAG: string = 'EntryAbility'

export default class EntryAbility extends UIAbility {
  private runtime?: SpoolSnapTapRuntime
  private opening?: Promise<boolean>
  private openGen: number = 0
  private stageGeneration: number = 0
  private element: bundleManager.ElementName | null = null
  private registered: boolean = false
  private watching: boolean = false
  private foreground: boolean = false
  private mainWindow?: window.Window
  private statusBarDarkContent: boolean = true
  private readerPermit?: TapPermit
  private readerCleanupPending: boolean = false
  private detach: Array<() => void> = []
  private scheduled: number = -1

  private readonly onNfcState = (state: nfcController.NfcState): void => {
    if (!this.foreground) return
    if (state !== nfcController.NfcState.STATE_ON) {
      this.stopReader()
      this.runtime?.readerUnavailable('NFC off')
    } else {
      this.runtime?.onNfcEnabled?.()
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

  private attachRuntime(runtime: SpoolSnapTapRuntime): void {
    this.runtime = runtime
    runtime.bind()
    if (this.foreground) runtime.resumeForeground()
    else runtime.pauseForBackground()
    runtime.setReader((enabled: boolean, token: TapPermit) => {
      if (enabled) this.startReader(token)
      else this.stopReader(token)
    })
  }

  private openRuntime(current: number): Promise<boolean> {
    if (this.stageGeneration !== current) return Promise.resolve(false)
    if (this.runtime) {
      this.attachRuntime(this.runtime)
      UiServices.hardwareChanged?.()
      return Promise.resolve(true)
    }
    if (this.opening) return this.opening
    const gen = ++this.openGen
    this.opening = Promise.resolve().then(async (): Promise<boolean> => {
      try {
        const runtime = await SpoolSnapTapRuntime.open(this.context)
        if (this.stageGeneration !== current) return false
        this.attachRuntime(runtime)
        UiServices.hardwareChanged?.()
        return true
      } catch {
        hilog.error(DOMAIN, LOG_TAG, 'Cannot open offline catalog or local storage')
        return false
      } finally {
        if (this.openGen === gen) this.opening = undefined
      }
    })
    return this.opening
  }

  private async start(stage: window.WindowStage, current: number): Promise<void> {
    UiServices.reopenRuntime = () => this.openRuntime(current)
    await this.openRuntime(current)
    if (this.stageGeneration !== current) return
    stage.loadContent('pages/Index', (error: BusinessError) => {
      if (this.stageGeneration !== current) {
        return
      }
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
      // Camera and controls rotate together, including on panels whose natural orientation is landscape.
      win.setPreferredOrientation(window.Orientation.AUTO_ROTATION).catch(() => {
        hilog.warn(DOMAIN, LOG_TAG, 'Automatic window rotation unavailable')
      })
      win.setWindowLayoutFullScreen(true).catch(() => {
        hilog.warn(DOMAIN, LOG_TAG, 'Full-screen immersive layout unavailable')
      })
      const generation = this.stageGeneration
      const refresh = (): void => {
        if (this.stageGeneration !== generation || this.scheduled !== -1) return
        this.scheduled = setTimeout(() => {
          this.scheduled = -1
          if (generation === this.stageGeneration) this.refreshMainWindowMetrics()
        }, 0)
      }
      this.listen(() => display.on('change', refresh), () => display.off('change', refresh))
      this.listen(() => win.on('windowSizeChange', refresh), () => win.off('windowSizeChange', refresh))
      this.listen(() => win.on('windowRectChange', refresh), () => win.off('windowRectChange', refresh))
      this.listen(() => win.on('avoidAreaChange', refresh), () => win.off('avoidAreaChange', refresh))
      if (canIUse('SystemCapability.Window.SessionManager') && display.isFoldable()) {
        this.listen(() => display.on('foldStatusChange', refresh), () => display.off('foldStatusChange', refresh))
        this.listen(() => display.on('foldDisplayModeChange', refresh), () => display.off('foldDisplayModeChange', refresh))
      }
      this.refreshMainWindowMetrics()
      UiServices.setStatusBarDarkContent = (darkContent: boolean) => {
        this.statusBarDarkContent = darkContent
        this.applyStatusBarContentColor(darkContent)
      }
      this.applyStatusBarContentColor(this.statusBarDarkContent)
    } catch {
      hilog.warn(DOMAIN, LOG_TAG, 'Window breakpoint hooks unavailable')
    }
  }

  private listen(add: () => void, remove: () => void): void {
    try {
      add()
      this.detach.push(remove)
    } catch {
      hilog.warn(DOMAIN, LOG_TAG, 'Window event unavailable')
    }
  }

  private detachWindowMetrics(): void {
    if (this.scheduled !== -1) clearTimeout(this.scheduled)
    this.scheduled = -1
    UiServices.setStatusBarDarkContent = undefined
    UiServices.windowLayout = undefined
    for (const remove of this.detach) {
      try {
        remove()
      } catch {
        hilog.warn(DOMAIN, LOG_TAG, 'Window listener cleanup failed')
      }
    }
    this.detach = []
    this.mainWindow = undefined
  }

  private refreshMainWindowMetrics(): void {
    const win = this.mainWindow
    if (!win) return
    try {
      const props = win.getWindowProperties()
      const rect = props.windowRect
      const ui = win.getUIContext()
      const w = ui.px2vp(rect.width)
      const h = ui.px2vp(rect.height)
      if (!(w > 0 && h > 0 && Number.isFinite(w) && Number.isFinite(h))) return
      const m = defaultWindowLayoutMetrics()
      m.widthBp = this.resolveWidthBreakpoint(w)
      m.heightBp = this.resolveHeightBreakpoint(w, h)
      m.winWidthVp = w
      m.winHeightVp = h
      m.isLandscape = w > h
      const sys = win.getWindowAvoidArea(window.AvoidAreaType.TYPE_SYSTEM)
      const cut = win.getWindowAvoidArea(window.AvoidAreaType.TYPE_CUTOUT)
      const nav = win.getWindowAvoidArea(window.AvoidAreaType.TYPE_NAVIGATION_INDICATOR)
      m.safeTopVp = ui.px2vp(Math.max(0, sys.topRect.height, cut.topRect.height))
      m.safeBottomVp = ui.px2vp(Math.max(0, nav.bottomRect.height, sys.bottomRect.height, cut.bottomRect.height))
      m.safeLeftVp = ui.px2vp(Math.max(0, sys.leftRect.width, cut.leftRect.width, nav.leftRect.width))
      m.safeRightVp = ui.px2vp(Math.max(0, sys.rightRect.width, cut.rightRect.width, nav.rightRect.width))
      this.measureDisplay(m, props)
      m.layoutRevision = ++revision
      UiServices.windowLayout = m
      UiServices.onWindowLayoutChanged?.(m)
    } catch {
      // A detached UIContext or incomplete frame must not replace the last stable snapshot.
      hilog.warn(DOMAIN, LOG_TAG, 'Window frame unavailable')
    }
  }

  private measureDisplay(m: WindowLayoutMetrics, props: window.WindowProperties): void {
    try {
      const screen = display.getDisplayByIdSync(props.displayId)
      const rotation = ((Number(screen.rotation) % 4) + 4) % 4
      m.displayRotationDeg = rotation * 90
      m.isFoldable = canIUse('SystemCapability.Window.SessionManager') && display.isFoldable()
      if (!m.isFoldable) return
      const status = display.getFoldStatus()
      m.foldStatus = Number(status)
      if (status !== display.FoldStatus.FOLD_STATUS_HALF_FOLDED || screen.id !== props.displayId) return
      let region: display.FoldCreaseRegion | undefined
      let live = false
      if (deviceInfo.sdkApiVersion >= 20) {
        try {
          region = screen.getLiveCreaseRegion()
          live = true
        } catch {
          // Some panels only expose the physical region.
        }
      }
      if (!region) {
        live = false
        region = display.getCurrentFoldCreaseRegion()
      } else {
        // A single visible hinge cannot identify the active axis of a multi-axis panel.
        try {
          const physical = display.getCurrentFoldCreaseRegion()
          if (physical.displayId === screen.id && physical.creaseRects.length > 1) return
        } catch {
          // A display-local live region is sufficient on single-axis hardware.
        }
      }
      const geometry: CreaseGeometry = {
        displayId: screen.id, regionDisplayId: region.displayId, live: live,
        naturalWidthPx: rotation % 2 ? screen.height : screen.width,
        naturalHeightPx: rotation % 2 ? screen.width : screen.height,
        density: props.windowRect.width / m.winWidthVp,
        windowRect: {
          left: props.windowRect.left, top: props.windowRect.top, width: props.windowRect.width, height: props.windowRect.height
        },
        rects: region.creaseRects.map((r: display.Rect): LayoutRect => {
          return { left: r.left, top: r.top, width: r.width, height: r.height }
        })
      }
      m.geometry = geometry
      const hover = resolveHoverLayout(m)
      if (hover) {
        m.foldCreaseTopVp = hover.upperEnd
        m.foldCreaseBottomVp = hover.lowerStart
      }
    } catch {
      hilog.warn(DOMAIN, LOG_TAG, 'Display geometry unavailable')
    }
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

  private applyStatusBarContentColor(darkContent: boolean, colorModeOverride?: number): void {
    const win = this.mainWindow
    if (!win) {
      return
    }
    const mode = colorModeOverride !== undefined ? colorModeOverride : this.context.config?.colorMode
    const isDarkTheme = mode === ConfigurationConstant.ColorMode.COLOR_MODE_DARK
    UiServices.appearance.dark = isDarkTheme
    UiServices.appearance.fontScale = this.context.config?.fontSizeScale ?? 1
    const contentColor = darkContent && !isDarkTheme ? '#142421' : '#FFFFFF'
    try {
      win.setWindowBackgroundColor(isDarkTheme || !darkContent ? '#000000' : '#F3F6F5')
    } catch {
      // Optional on mock/headless windows.
    }
    win.setWindowSystemBarProperties({
      statusBarColor: '#00000000',
      statusBarContentColor: contentColor,
      navigationBarColor: '#00000000',
      navigationBarContentColor: contentColor
    }).catch(() => {
      hilog.warn(DOMAIN, LOG_TAG, 'Status bar property update failed')
    })
  }

  onConfigurationUpdate(newConfig: Configuration): void {
    this.applyStatusBarContentColor(this.statusBarDarkContent, newConfig?.colorMode)
    UiServices.appearance.fontScale = newConfig.fontSizeScale ?? UiServices.appearance.fontScale
    this.refreshMainWindowMetrics()
  }

  onForeground(): void {
    this.foreground = true
    this.runtime?.resumeForeground()
    this.refreshMainWindowMetrics()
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

  // Register only during an active foreground NFC operation or Inspector live watch. Never retain TagInfo in global storage.
  private startReader(token: TapPermit): void {
    if (this.readerCleanupPending) this.stopReader()
    if (this.readerCleanupPending || this.registered) {
      if (this.readerCleanupPending || token !== this.readerPermit) this.runtime?.readerUnavailable('Reader cleanup pending')
      return
    }
    try {
      if (!this.foreground || !this.element || !nfcController.isNfcOpen()) {
        this.runtime?.readerUnavailable('NFC unavailable')
        return
      }
      const current = ++this.generation
      this.readerPermit = token
      this.registered = true
      if (canIUse('SystemCapability.Communication.NFC.Tag')) {
        tag.on('readerMode', this.element, [tag.NFC_A, tag.NFC_V], (error: BusinessError, info: tag.TagInfo) => {
          if (current !== this.generation || !this.registered || token !== this.readerPermit) {
            return
          }
          if (error && error.code) {
            this.runtime?.readerUnavailable('Reader dispatch failed')
            hilog.warn(DOMAIN, LOG_TAG, 'Tag dispatch failed: %{public}d', error.code)
            return
          }
          if (!info) {
            this.runtime?.readerUnavailable('Reader dispatch empty')
            return
          }
          this.runtime?.onTagDiscovered(info, token)
        })
      } else throw new Error('NFC unavailable')
    } catch (error) {
      this.registered = false
      this.readerPermit = undefined
      this.generation++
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
    this.runtime?.pauseForBackground()
    this.stopReader()
  }

  onWindowStageDestroy(): void {
    this.stageGeneration++
    this.openGen++
    this.opening = undefined
    UiServices.reopenRuntime = undefined
    this.detachWindowMetrics()
    this.onBackground()
    this.runtime?.unbind()
    // Stage recreation reuses this Ability-owned runtime, even during RF verification.
  }

  private stopReader(token?: TapPermit): void {
    if (token && token !== this.readerPermit) return
    if ((!this.registered && !this.readerCleanupPending) || !this.element) return
    this.readerPermit = undefined
    this.registered = false
    this.generation++
    try {
      if (canIUse('SystemCapability.Communication.NFC.Tag')) {
        tag.off('readerMode', this.element)
      } else throw new Error('NFC unavailable')
      this.readerCleanupPending = false
    } catch (error) {
      const code = (error as BusinessError)?.code
      if (code === 3100203) {
        // OS or NFC-off already revoked readerMode; clear pending flag so future reads never deadlock.
        this.readerCleanupPending = false
        return
      }
      this.readerCleanupPending = true
      hilog.warn(DOMAIN, LOG_TAG, 'Reader cleanup failed: %{public}d', code)
    }
  }
}
