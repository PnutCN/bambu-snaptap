// SPDX-License-Identifier: GPL-3.0-or-later
import { abilityAccessCtrl, bundleManager, common } from '@kit.AbilityKit'
import { CameraPreview, centerRgb, CoreVisionOcrService, OcrStatus } from '../vision/CoreVisionOcrService'
import { HarmonyDesignTokens as D } from '../theme/HarmonyDesignTokens'
import {
  computeCameraSurfaceRect,
  resolveHoverLayout,
  resolvePaneBudget,
  isSmallSquare,
  useSideRailTabs
} from '../theme/BreakpointSystem'
import type { HoverLayout, PaneBudget } from '../theme/BreakpointSystem'
import { connectWindowLayout, WindowLayoutState } from '../theme/WindowLayoutStore'
import {
  FilamentVariant,
  HardwareState,
  LabColor,
  MatchCandidate,
  PrinterEcosystem as Eco,
  TagChipFamily,
  UiServices
} from './UiModels'
import { rgbToLab } from '../domain/ColorMath'
import { OcrSignals, StickyOcrAccumulator, StickyToken } from '../domain/OcrNormalizer'
import { protocol } from './Ecosystems'
import { rgbHex } from './CatalogData'
import { FilamentSwatch } from './SwatchView'
import { bilingualTitle, CircularIconBtn, isZhLocale, matchReasonResource } from './Shared'

enum PreviewState { Idle, Starting, Ready, Denied, Unavailable }

export interface SnapFrozenPayload {
  candidates: MatchCandidate[]
  status: OcrStatus
  primaryHex: string
  secondaryHex: string
  primaryLab?: LabColor
  secondaryLab?: LabColor
  ocrText: string
  ocrSignals?: OcrSignals
  ocrOnly: boolean
  pills: string[]
}

@ComponentV2
struct SnapToolPill {
  @Require @Param icon: Resource
  @Require @Param label: Resource
  @Param active: boolean = false
  @Param dotHex: string = ''
  @Event onTap: () => void = () => {}

  build() {
    Row({ space: 6 }) {
      if (this.dotHex) {
        Column()
          .width(12)
          .height(12)
          .borderRadius(6)
          .backgroundColor(this.dotHex)
          .border({ width: 1, color: '#80000000' })
      } else {
        Image(this.icon)
          .width(15)
          .height(15)
          .fillColor(this.active ? D.cameraBrandOn : '#FFFFFF')
      }
      Text(this.label)
        .fontSize(12)
        .fontWeight(FontWeight.Medium)
        .fontColor(this.active ? D.cameraBrandOn : '#FFFFFF')
        .maxLines(1)
        .maxFontScale(1.2)
    }
    .height(36)
    .padding({ left: 12, right: 12 })
    .backgroundColor(this.active ? D.cameraBrand : D.cameraGlass)
    .backgroundBlurStyle(this.active ? BlurStyle.NONE : BlurStyle.Thin)
    .borderRadius(D.pill)
    .border({ width: 0.5, color: this.active ? D.cameraBrand : D.cameraGlassBorder })
    .responseRegion({ x: 0, y: -6, width: '100%', height: 48 })
    .onClick(() => this.onTap())
  }
}

@ComponentV2
struct SnapSideAction {
  @Require @Param icon: Resource
  @Require @Param label: Resource
  @Param compact: boolean = false
  @Event onTap: () => void = () => {}

  build() {
    Column({ space: 4 }) {
      Stack() {
        Column()
          .width(this.compact ? 36 : 42)
          .height(this.compact ? 36 : 42)
          .borderRadius(this.compact ? 18 : 21)
          .backgroundColor(D.cameraGlass)
          .backgroundBlurStyle(BlurStyle.Thin)
          .border({ width: 0.5, color: D.cameraGlassBorder })
        Image(this.icon)
          .width(this.compact ? 18 : 20)
          .height(this.compact ? 18 : 20)
          .fillColor('#FFFFFF')
      }
      Text(this.label)
        .fontSize(this.compact ? 10 : 11)
        .fontColor('#E0FFFFFF')
        .maxLines(1)
        .maxFontScale(1.15)
    }
    .width(this.compact ? 54 : 64)
    .height(this.compact ? 56 : 64)
    .justifyContent(FlexAlign.Center)
    .onClick(() => this.onTap())
  }
}

@ComponentV2
export struct SnapTab {
  @Param active: boolean = false
  @Param paused: boolean = false
  @Param ecosystem: Eco = Eco.AMS_COMPATIBLE
  @Param hardware: HardwareState = HardwareState.Unknown
  @Event matches: (payload: SnapFrozenPayload) => void = () => {}
  @Event quickWrite: (variant: FilamentVariant) => void = () => {}
  @Event manual: () => void = () => {}
  @Event chooseEcosystem: () => void = () => {}
  @Event openSettings: () => void = () => {}

  @Local layout: WindowLayoutState = connectWindowLayout()
  @Local private state: PreviewState = PreviewState.Idle
  @Local private rgb: number[] = []
  @Local private secondRgb: number[] = []
  @Local private torchOn: boolean = false
  @Local private hasFlash: boolean = false
  @Local private ocrOnly: boolean = false
  @Local private ocrUnsupported: boolean = false
  @Local private ocrTokens: StickyToken[] = []
  @Local private liveTop: MatchCandidate[] = []
  @Local private busy: boolean = false
  @Local private containerWidthVp: number = 0
  @Local private containerHeightVp: number = 0

  private surface: XComponentController = new XComponentController()
  private camera: CameraPreview = new CameraPreview()
  private ocr: CoreVisionOcrService = new CoreVisionOcrService()
  private ocrAcc: StickyOcrAccumulator = new StickyOcrAccumulator(6)
  private timer: number = -1
  private generation: number = 0
  private sampling: boolean = false
  private ocrTick: number = 0
  private pending: Promise<void> = Promise.resolve()
  private surfaceReady: boolean = false
  private activeSurfaceId: string = ''
  private permissionPrompted: boolean = false
  private surfaceWidthVp: number = 0
  private surfaceHeightVp: number = 0

  @Monitor('active')
  onActiveChanged(): void {
    if (!this.active) {
      this.stop()
    } else {
      this.tryAutoStart()
    }
  }

  @Monitor('paused')
  onPausedChanged(): void {
    if (this.active && !this.paused && this.state === PreviewState.Ready) {
      this.sample(false)
    }
  }

  @Monitor('layout.metrics')
  onLayoutOrientationChanged(): void {
    if (this.state === PreviewState.Ready) {
      this.camera.syncPreviewRotation()
      this.syncSurfaceAspectRect()
    }
  }

  aboutToDisappear(): void {
    this.stop()
  }

  private isCompactOuter(): boolean {
    return this.layout.widthBp === 'xs' || isSmallSquare(this.layout.metrics)
  }

  @Local private containerLeftVp: number = 0
  @Local private containerTopVp: number = 0

  private hover(): HoverLayout | undefined {
    return resolveHoverLayout(this.layout.metrics, {
      left: this.containerLeftVp, top: this.containerTopVp,
      width: this.containerWidthVp || this.layout.winWidthVp,
      height: this.containerHeightVp || this.layout.winHeightVp
    })
  }

  private isHoverMode(): boolean {
    return !!this.hover()
  }

  private snapBudget(): PaneBudget {
    const net = this.containerHeightVp - this.layout.safeTopVp -
      (useSideRailTabs(this.layout.metrics) ? this.layout.safeBottomVp : 0)
    return resolvePaneBudget('Snap', this.layout.metrics, net)
  }

  private isSplitMode(): boolean {
    return this.state === PreviewState.Ready && this.snapBudget().split
  }

  private effectiveWidthVp(): number {
    return this.containerWidthVp || this.layout.winWidthVp - (useSideRailTabs(this.layout.metrics) ? 84 : 0)
  }

  private cockpitWidthVp(): number {
    return this.snapBudget().right + this.layout.safeRightVp
  }

  private splitCameraWidthVp(): number {
    return this.snapBudget().left + this.layout.safeLeftVp
  }

  private isTightCockpit(): boolean {
    return this.isCompactOuter() || (this.isSplitMode() && this.cockpitWidthVp() < 320)
  }

  private isCameraPermissionGranted(): boolean {
    try {
      const info = bundleManager.getBundleInfoForSelfSync(bundleManager.BundleFlag.GET_BUNDLE_INFO_WITH_APPLICATION)
      const tokenId = info.appInfo?.accessTokenId
      if (tokenId === undefined) {
        return false
      }
      const status = abilityAccessCtrl.createAtManager().checkAccessTokenSync(tokenId, 'ohos.permission.CAMERA')
      return status === abilityAccessCtrl.GrantStatus.PERMISSION_GRANTED
    } catch {
      return false
    }
  }

  private tryAutoStart(): void {
    if (!this.active || !this.surfaceReady) {
      return
    }
    if (this.state === PreviewState.Ready || this.state === PreviewState.Starting) {
      return
    }
    if (this.isCameraPermissionGranted()) {
      // Returning users who already granted CAMERA get instant automatic preview.
      this.enable(false)
    } else if (this.permissionPrompted) {
      // Previously denied in this session; keep actionable enable/manual buttons visible.
      this.state = PreviewState.Denied
    } else {
      // AppGallery compliance: never auto-prompt CAMERA on first launch without explicit user tap.
      this.state = PreviewState.Idle
    }
  }

  private stop(): void {
    this.generation++
    clearInterval(this.timer)
    this.timer = -1
    this.state = PreviewState.Idle
    this.torchOn = false
    this.busy = false
    this.sampling = false
    this.pending = this.pending.then(async () => {
      await this.camera.release()
      await this.ocr.release()
    })
  }

  private syncSurfaceAspectRect(): void {
    if (this.state !== PreviewState.Ready || this.surfaceWidthVp <= 0 || this.surfaceHeightVp <= 0) {
      return
    }
    const stream = this.camera.previewSize()
    if (stream.width <= 0 || stream.height <= 0) {
      return
    }
    try {
      const uiContext = this.getUIContext()
      const containerW = uiContext.vp2px(this.surfaceWidthVp)
      const containerH = uiContext.vp2px(this.surfaceHeightVp)
      const rot = this.camera.syncPreviewRotation()
      const rect = computeCameraSurfaceRect(containerW, containerH, stream.width, stream.height, rot)
      if (rect) {
        this.surface.setXComponentSurfaceRect({
          offsetX: rect.offsetX,
          offsetY: rect.offsetY,
          surfaceWidth: rect.surfaceWidth,
          surfaceHeight: rect.surfaceHeight
        })
      }
    } catch {
      // Fall back to default XComponent fill if surface rect is unavailable.
    }
  }

  private async enable(userInitiated: boolean): Promise<void> {
    if (!this.surfaceReady) {
      return
    }
    const token = ++this.generation
    this.state = PreviewState.Starting
    const hostContext = this.getUIContext().getHostContext() as common.UIAbilityContext | undefined
    if (!hostContext) {
      this.state = PreviewState.Unavailable
      return
    }
    try {
      let granted = this.isCameraPermissionGranted()
      if (!granted) {
        const atManager = abilityAccessCtrl.createAtManager()
        const permission = await atManager.requestPermissionsFromUser(hostContext, ['ohos.permission.CAMERA'])
        if (token !== this.generation || !this.active) {
          return
        }
        granted = permission.authResults[0] === 0
        if (!granted && userInitiated && permission.dialogShownResults && permission.dialogShownResults[0] === false) {
          try {
            const results = await atManager.requestPermissionOnSetting(hostContext, ['ohos.permission.CAMERA'])
            if (token !== this.generation || !this.active) {
              return
            }
            granted = results[0] === abilityAccessCtrl.GrantStatus.PERMISSION_GRANTED
          } catch {
            granted = false
          }
        }
      }
      if (!granted) {
        if (token === this.generation) {
          this.state = PreviewState.Denied
        }
        return
      }
      const id = this.surface.getXComponentSurfaceId()
      this.activeSurfaceId = id
      this.pending = this.pending.then(async () => {
        if (token !== this.generation || !this.active) {
          return
        }
        const ok = await this.camera.start(hostContext, id)
        if (token === this.generation) {
          this.state = ok ? PreviewState.Ready : PreviewState.Unavailable
          this.hasFlash = ok ? this.camera.hasFlash() : false
          if (ok) {
            this.ocrTick = 0
            this.syncSurfaceAspectRect()
            clearInterval(this.timer)
            // Smooth 220ms (~4.5 fps) live reticle color sampling with immediate first OCR check
            this.timer = setInterval(() => this.sample(false), 220)
            this.sample(false)
          }
        }
      })
      await this.pending
    } catch {
      if (token === this.generation) {
        this.state = PreviewState.Unavailable
      }
    }
  }

  private pillDisplayLabel(token: StickyToken): string {
    return isZhLocale() ? token.displayLabel : token.displayLabelEn
  }

  private latchOcrText(rawText: string): void {
    const changed = this.ocrAcc.ingest(rawText, UiServices.actions?.catalog() ?? [])
    if (changed) {
      this.ocrTokens = this.ocrAcc.visibleTokens()
    }
  }

  private runMatcher(topK: number): MatchCandidate[] {
    const primaryLab = this.rgb.length === 3 ? rgbToLab(this.rgb[0], this.rgb[1], this.rgb[2]) : null
    const secondaryLab = this.secondRgb.length === 3
      ? rgbToLab(this.secondRgb[0], this.secondRgb[1], this.secondRgb[2])
      : null
    const signals = this.ocrAcc.hasActiveContent() ? this.ocrAcc.buildSignals() : undefined
    const text = this.ocrAcc.summaryText(isZhLocale())
    if (UiServices.matchQuery) {
      return UiServices.matchQuery({
        primaryLab: primaryLab,
        secondaryLab: secondaryLab,
        ocrSignals: signals,
        ocrText: signals ? undefined : text,
        ignoreColor: this.ocrOnly,
        topK: topK
      }).candidates
    }
    if (primaryLab && UiServices.match) {
      return UiServices.match(primaryLab, text).slice(0, topK)
    }
    return []
  }

  private sample(capture: boolean): void {
    if (this.state !== PreviewState.Ready || this.busy || (!capture && (this.paused || this.sampling))) {
      return
    }
    const token = this.generation
    this.sampling = true
    this.busy = capture
    const tick = this.ocrTick++
    const shouldOcr = !this.ocrUnsupported && (capture || tick === 0 || tick % 2 === 0)

    this.pending = this.pending.then(async () => {
      if (this.generation !== token) {
        return
      }
      const frame = await this.camera.frame()
      try {
        const rgb = await centerRgb(frame)
        if (token === this.generation) {
          this.rgb = [rgb.r, rgb.g, rgb.b]
          let status = this.ocrUnsupported ? OcrStatus.Unsupported : OcrStatus.Empty
          if (shouldOcr) {
            const label = await this.ocr.recognizeFromPixelMap(frame)
            status = label.status
            if (token === this.generation) {
              if (label.status === OcrStatus.Unsupported) {
                this.ocrUnsupported = true
                if (this.ocrOnly) {
                  this.ocrOnly = false
                }
              } else if (label.text.length > 0) {
                this.latchOcrText(label.text)
              }
            }
          }
          if (token === this.generation) {
            const ranked = this.runMatcher(capture ? 6 : 3)
            this.liveTop = ranked.slice(0, 3)
            if (capture) {
              const pLab = rgbToLab(rgb.r, rgb.g, rgb.b)
              const sLab = this.secondRgb.length === 3
                ? rgbToLab(this.secondRgb[0], this.secondRgb[1], this.secondRgb[2])
                : undefined
              const signals = this.ocrAcc.hasActiveContent() ? this.ocrAcc.buildSignals() : undefined
              const zh = isZhLocale()
              this.matches({
                candidates: ranked,
                status: this.ocrTokens.length > 0 ? OcrStatus.Text : status,
                primaryHex: this.hex(this.rgb),
                secondaryHex: this.secondRgb.length === 3 ? this.hex(this.secondRgb) : '',
                primaryLab: pLab,
                secondaryLab: sLab,
                ocrText: this.ocrAcc.summaryText(zh),
                ocrSignals: signals,
                ocrOnly: this.ocrOnly,
                pills: this.ocrTokens.map((t: StickyToken) => this.pillDisplayLabel(t))
              })
            }
          }
        }
      } finally {
        await frame.release()
      }
    }).catch(() => {
      if (capture && token === this.generation) {
        this.stop()
        this.state = PreviewState.Unavailable
      }
    }).finally(() => {
      this.sampling = false
      if (capture && token === this.generation) {
        this.busy = false
      }
    })
  }

  private toggleTorch(): void {
    const next = !this.torchOn
    if (this.camera.setTorch(next)) {
      this.torchOn = next
    }
  }

  private toggleSecondColor(): void {
    if (this.secondRgb.length === 3) {
      this.secondRgb = []
    } else if (this.rgb.length === 3) {
      this.secondRgb = [this.rgb[0], this.rgb[1], this.rgb[2]]
    }
    this.liveTop = this.runMatcher(3)
  }

  private toggleOcrOnly(): void {
    if (this.ocrUnsupported) {
      return
    }
    this.ocrOnly = !this.ocrOnly
    this.liveTop = this.runMatcher(3)
  }

  private resetSignals(): void {
    this.secondRgb = []
    this.ocrAcc.reset()
    this.ocrTokens = []
    this.ocrOnly = false
    this.liveTop = this.runMatcher(3)
  }

  private dismissToken(tokenId: string): void {
    if (this.ocrAcc.dismiss(tokenId)) {
      this.ocrTokens = this.ocrAcc.visibleTokens()
      this.liveTop = this.runMatcher(3)
    }
  }

  private hex(arr: number[]): string {
    if (arr.length < 3) return ''
    return '#' + arr.map((channel: number) => channel.toString(16).padStart(2, '0')).join('').toUpperCase()
  }

  private hasNfcBanner(): boolean {
    if (this.hardware === HardwareState.NoClassic && protocol(this.ecosystem).chip === TagChipFamily.MIFARE_CLASSIC_1K) {
      return true
    }
    return this.hardware === HardwareState.Disabled || this.hardware === HardwareState.NoHardware
  }

  private nfcBannerText(): Resource {
    if (this.hardware === HardwareState.NoClassic) return $r('app.string.no_classic')
    return this.hardware === HardwareState.Disabled ? $r('app.string.nfc_off') : $r('app.string.no_hardware')
  }

  private message(): Resource {
    if (this.state === PreviewState.Denied) return $r('app.string.camera_denied')
    if (this.state === PreviewState.Unavailable) return $r('app.string.camera_unavailable')
    return $r('app.string.reason_camera')
  }

  @Builder
  diagnosticBanners() {
    if (this.ocrUnsupported && this.state === PreviewState.Ready) {
      Row({ space: 8 }) {
        Image($r('app.media.text_only')).width(15).height(15).fillColor('#FFD699')
        Text($r('app.string.ocr_unsupported'))
          .fontSize(12)
          .fontColor('#FFE8C2')
          .layoutWeight(1)
          .maxLines(2)
          .textOverflow({ overflow: TextOverflow.Ellipsis })
      }
      .width('100%')
      .padding({ left: 12, right: 12, top: 7, bottom: 7 })
      .backgroundColor(D.cameraGlassStrong)
      .backgroundBlurStyle(BlurStyle.Thin)
      .borderRadius(12)
      .border({ width: 0.5, color: '#55FFD699' })
    }

    if (this.hasNfcBanner()) {
      Row({ space: 8 }) {
        Image($r('app.media.warning')).width(16).height(16).fillColor('#FF9642')
        Text(this.nfcBannerText())
          .fontSize(12)
          .fontColor('#F5F5F5')
          .layoutWeight(1)
          .maxLines(2)
          .textOverflow({ overflow: TextOverflow.Ellipsis })
      }
      .width('100%')
      .padding({ left: 12, right: 12, top: 8, bottom: 8 })
      .backgroundColor(D.cameraGlassStrong)
      .backgroundBlurStyle(BlurStyle.Thin)
      .borderRadius(12)
      .border({ width: 0.5, color: '#66FF9642' })
      .onClick(() => {
        if (this.hardware === HardwareState.NoClassic) {
          this.chooseEcosystem()
        }
      })
    }
  }

  @Builder
  topHudBar(applyTopSafe: boolean, includeBanners: boolean = true) {
    Column({ space: 8 }) {
      Row({ space: this.isCompactOuter() ? 6 : 8 }) {
        if (this.ocrTokens.length > 0) {
          Scroll() {
            Row({ space: 6 }) {
              ForEach(this.ocrTokens, (token: StickyToken) => {
                Row({ space: 4 }) {
                  Text(this.pillDisplayLabel(token))
                    .fontSize(12)
                    .fontWeight(600)
                    .fontColor(D.cameraBrandOn)
                    .maxLines(1)
                  Image($r('app.media.close'))
                    .width(12)
                    .height(12)
                    .fillColor(D.cameraBrandOn)
                }
                .height(34)
                .padding({ left: 11, right: 9 })
                .backgroundColor(D.cameraBrand)
                .borderRadius(D.pill)
                .responseRegion({ x: 0, y: -7, width: '100%', height: 48 })
                .onClick(() => this.dismissToken(token.id))
              }, (token: StickyToken) => token.id)
            }
          }
          .scrollable(ScrollDirection.Horizontal)
          .scrollBar(BarState.Off)
          .layoutWeight(1)
        } else {
          Row() {
            Text($r('app.string.snap_hint'))
              .fontSize(this.isCompactOuter() ? 11 : 12)
              .fontColor('#EBF5F7FA')
              .maxLines(1)
              .textOverflow({ overflow: TextOverflow.Ellipsis })
          }
          .layoutWeight(1)
          .height(38)
          .padding({ left: 12, right: 12 })
          .backgroundColor(D.cameraGlass)
          .backgroundBlurStyle(BlurStyle.Thin)
          .borderRadius(D.pill)
          .border({ width: 0.5, color: D.cameraGlassBorder })
        }

        // Compact ecosystem switcher pill
        Row({ space: 4 }) {
          Text(protocol(this.ecosystem).badge)
            .fontSize(12)
            .fontWeight(600)
            .fontColor('#FFFFFF')
            .maxLines(1)
          Image($r('app.media.chevron_down'))
            .width(14)
            .height(14)
            .fillColor('#CCFFFFFF')
        }
        .height(38)
        .padding({ left: 10, right: 8 })
        .backgroundColor(D.cameraGlass)
        .backgroundBlurStyle(BlurStyle.Thin)
        .borderRadius(D.pill)
        .border({ width: 0.5, color: D.cameraGlassBorder })
        .responseRegion({ x: 0, y: -5, width: '100%', height: 48 })
        .onClick(() => this.chooseEcosystem())

        CircularIconBtn({
          icon: $r('app.media.settings'),
          iconColor: '#FFFFFF',
          bgColor: D.cameraGlass,
          ringColor: D.cameraGlassBorder,
          label: $r('app.string.settings'),
          btnSize: 38,
          iconSize: 20,
          frosted: true,
          action: () => this.openSettings()
        })
      }.width('100%').alignItems(VerticalAlign.Center)

      if (includeBanners) {
        this.diagnosticBanners()
      }
    }
    .width('100%')
    .padding({
      left: (this.isCompactOuter() ? 10 : 16) + (this.isSplitMode() ? 0 : this.layout.safeLeftVp),
      right: (this.isCompactOuter() ? 10 : 16) + this.layout.safeRightVp,
      top: applyTopSafe ? Math.max(12, this.layout.safeTopVp + 6) : 12
    })
  }

  @Builder
  reticleOverlay() {
    // Center-aligned Stack locks the crosshair dot strictly to (50%, 50%) matching centerRgb().
    Stack({ alignContent: Alignment.Center }) {
      Stack() {
        Column()
          .width(this.isCompactOuter() ? 68 : 96)
          .height(this.isCompactOuter() ? 68 : 96)
          .borderRadius(this.isCompactOuter() ? 34 : 48)
          .backgroundColor(Color.Transparent)
          .border({ width: 2.5, color: '#D9FFFFFF' })
        Column()
          .width(this.isCompactOuter() ? 58 : 84)
          .height(this.isCompactOuter() ? 58 : 84)
          .borderRadius(this.isCompactOuter() ? 29 : 42)
          .backgroundColor(Color.Transparent)
          .border({ width: 4, color: this.rgb.length === 3 ? this.hex(this.rgb) : D.cameraBrand })
        Column()
          .width(8)
          .height(8)
          .borderRadius(4)
          .backgroundColor(this.rgb.length === 3 ? this.hex(this.rgb) : '#FFFFFF')
          .border({ width: 1, color: '#88000000' })
      }
      .onClick(() => {
        if (this.isHoverMode()) return
        this.camera.focusCenter()
        this.sample(false)
      })

      if (this.ocrOnly) {
        Row({ space: 6 }) {
          Image($r('app.media.text_only')).width(14).height(14).fillColor(D.cameraBrand)
          Text($r('app.string.snap_text_only_active'))
            .fontSize(12)
            .fontWeight(FontWeight.Medium)
            .fontColor('#FFFFFF')
        }
        .padding({ left: 12, right: 12, top: 6, bottom: 6 })
        .backgroundColor(D.cameraGlassStrong)
        .backgroundBlurStyle(BlurStyle.Thin)
        .borderRadius(D.pill)
        .border({ width: 0.5, color: D.cameraGlassBorder })
        .offset({ y: this.isCompactOuter() ? 52 : 68 })
      } else if (this.rgb.length === 3) {
        Row({ space: 8 }) {
          Column()
            .width(12)
            .height(12)
            .borderRadius(6)
            .backgroundColor(this.hex(this.rgb))
            .border({ width: 1, color: '#CCFFFFFF' })
          Text($r('app.string.snap_color_locked', this.hex(this.rgb)))
            .fontSize(12)
            .fontWeight(600)
            .fontColor('#FFFFFF')
            .fontFamily('monospace')
            .fontFeature(D.tabularFeature)
        }
        .padding({ left: 12, right: 12, top: 6, bottom: 6 })
        .backgroundColor(D.cameraGlassStrong)
        .backgroundBlurStyle(BlurStyle.Thin)
        .borderRadius(D.pill)
        .border({ width: 0.5, color: D.cameraGlassBorder })
        .offset({ y: this.isCompactOuter() ? 52 : 68 })
      }
    }
    .width('100%')
    .height('100%')
    .hitTestBehavior(HitTestMode.Transparent)
  }

  @Builder
  liveTopCard() {
    if (this.liveTop.length > 0) {
      Row({ space: this.isTightCockpit() ? 8 : 10 }) {
        FilamentSwatch({
          colorsHex: this.liveTop[0].variant.colorHexes,
          colorType: this.liveTop[0].variant.colorType,
          finish: this.liveTop[0].variant.finish,
          alphaValue: this.liveTop[0].variant.alpha,
          boxSize: this.isTightCockpit() ? 36 : 40,
          cornerRadius: 8,
          showFinishTag: false
        })

        Column({ space: 2 }) {
          Row({ space: 6 }) {
            Text(bilingualTitle(this.liveTop[0].variant))
              .fontSize(this.isTightCockpit() ? 13 : 14)
              .fontWeight(600)
              .fontColor('#FFFFFF')
              .maxLines(1)
              .textOverflow({ overflow: TextOverflow.Ellipsis })
              .layoutWeight(1)
            Text(this.liveTop[0].scorePercent + '%')
              .fontSize(12)
              .fontWeight(FontWeight.Bold)
              .fontColor(D.cameraBrand)
              .fontFeature(D.tabularFeature)
          }.width('100%')

          Row({ space: 4 }) {
            Text(matchReasonResource(this.liveTop[0].reasonKind))
              .fontSize(11)
              .fontColor('#B8FFFFFF')
              .maxLines(1)
              .textOverflow({ overflow: TextOverflow.Ellipsis })
            if (this.liveTop[0].deltaE !== null) {
              Text('· ΔE ' + this.liveTop[0].deltaE!.toFixed(1))
                .fontSize(11)
                .fontColor('#B8FFFFFF')
                .fontFeature(D.tabularFeature)
                .maxLines(1)
            }
          }.width('100%')
        }.layoutWeight(1).alignItems(HorizontalAlign.Start)

        if (!this.isTightCockpit() && this.liveTop.length > 1) {
          Row({ space: 4 }) {
            ForEach(this.liveTop.slice(1, 3), (runner: MatchCandidate) => {
              Column()
                .width(14)
                .height(14)
                .borderRadius(7)
                .backgroundColor(rgbHex(runner.variant.primaryRgbaHex))
                .border({ width: 1, color: '#A6FFFFFF' })
            }, (runner: MatchCandidate) => runner.variant.id)
          }
        }

        Button(this.ecosystem === Eco.SNAPMAKER_U1 || (this.ecosystem === Eco.AMS_COMPATIBLE && !this.liveTop[0].variant.isWritable)
          ? $r('app.string.action_view') : $r('app.string.action_write'))
          .height(34)
          .constraintSize({ minWidth: this.isTightCockpit() ? 50 : 58 })
          .padding({ left: this.isTightCockpit() ? 10 : 14, right: this.isTightCockpit() ? 10 : 14 })
          .fontSize(12)
          .fontWeight(FontWeight.Bold)
          .fontColor(D.cameraBrandOn)
          .backgroundColor(D.cameraBrand)
          .borderRadius(D.pill)
          .responseRegion({ x: 0, y: -7, width: '100%', height: 48 })
          .onClick(() => {
            const top = this.liveTop[0].variant
            if (this.ecosystem === Eco.AMS_COMPATIBLE && !top.isWritable) {
              this.sample(true)
            } else {
              this.quickWrite(top)
            }
          })
      }
      .width('100%')
      .padding({ left: this.isTightCockpit() ? 10 : 12, right: 10, top: 10, bottom: 10 })
      .backgroundColor(D.cameraCardBg)
      .backgroundBlurStyle(BlurStyle.Thin)
      .borderRadius(D.cardRadius)
      .border({ width: 0.5, color: D.cameraGlassBorder })
      .onClick(() => this.sample(true))
    }
  }

  @Builder
  controlsDock() {
    Column({ space: this.isCompactOuter() ? 8 : 12 }) {
      // Tool pills row (reactive @ComponentV2 SnapToolPill)
      Scroll() {
        Row({ space: 8 }) {
          if (this.hasFlash) {
            SnapToolPill({
              icon: this.torchOn ? $r('app.media.torch_on') : $r('app.media.torch_off'),
              label: this.torchOn ? $r('app.string.snap_torch_on') : $r('app.string.snap_torch_off'),
              active: this.torchOn,
              dotHex: '',
              onTap: () => this.toggleTorch()
            })
          }
          SnapToolPill({
            icon: $r('app.media.dual_color'),
            label: this.secondRgb.length === 3 ? $r('app.string.snap_second_color_set') : $r('app.string.snap_second_color_add'),
            active: this.secondRgb.length === 3,
            dotHex: this.secondRgb.length === 3 ? this.hex(this.secondRgb) : '',
            onTap: () => this.toggleSecondColor()
          })
          if (!this.ocrUnsupported) {
            SnapToolPill({
              icon: $r('app.media.text_only'),
              label: this.ocrOnly ? $r('app.string.snap_text_only_on') : $r('app.string.snap_text_only_off'),
              active: this.ocrOnly,
              dotHex: '',
              onTap: () => this.toggleOcrOnly()
            })
          }
        }
      }
      .scrollable(ScrollDirection.Horizontal)
      .scrollBar(BarState.Off)
      .width('100%')

      // Live top-1 preview card
      this.liveTopCard()

      // 3-slot balanced shutter deck: Reset | Big Green Shutter | Catalog
      Row() {
        if (this.ocrTokens.length > 0 || this.secondRgb.length === 3 || this.ocrOnly) {
          SnapSideAction({
            icon: $r('app.media.refresh'),
            label: $r('app.string.snap_reset'),
            compact: this.isCompactOuter(),
            onTap: () => this.resetSignals()
          })
        } else {
          Blank().width(this.isCompactOuter() ? 54 : 64)
        }

        Blank()

        Stack() {
          Column()
            .width(this.isCompactOuter() ? 58 : 72)
            .height(this.isCompactOuter() ? 58 : 72)
            .borderRadius(this.isCompactOuter() ? 29 : 36)
            .backgroundColor(Color.Transparent)
            .border({ width: 3, color: this.busy ? '#73FFFFFF' : '#FFFFFF' })
          Column()
            .width(this.isCompactOuter() ? 46 : 58)
            .height(this.isCompactOuter() ? 46 : 58)
            .borderRadius(this.isCompactOuter() ? 23 : 29)
            .backgroundColor(this.busy ? D.cameraGlass : D.cameraBrand)
          if (this.busy) {
            LoadingProgress().width(24).height(24).color('#FFFFFF')
          } else {
            Text($r('app.string.snap_shutter_short'))
              .fontSize(this.isCompactOuter() ? 13 : 15)
              .fontWeight(FontWeight.Bold)
              .fontColor(D.cameraBrandOn)
          }
        }
        .width(this.isCompactOuter() ? 58 : 72)
        .height(this.isCompactOuter() ? 58 : 72)
        .accessibilityText($r('app.string.shutter'))
        .onClick(() => {
          if (!this.busy) {
            this.sample(true)
          }
        })

        Blank()

        SnapSideAction({
          icon: $r('app.media.catalog'),
          label: $r('app.string.snap_browse_catalog'),
          compact: this.isCompactOuter(),
          onTap: () => this.manual()
        })
      }
      .width('100%')
      .padding({ left: this.isCompactOuter() ? 4 : 8, right: this.isCompactOuter() ? 4 : 8 })
      .alignItems(VerticalAlign.Center)
    }
    .width('100%')
  }

  @Builder
  cockpitIdleTips() {
    Column({ space: 10 }) {
      Text($r('app.string.snap_cockpit_title'))
        .fontSize(14)
        .fontWeight(600)
        .fontColor('#FFFFFF')
        .width('100%')
      Text($r('app.string.snap_cockpit_tip_ocr'))
        .fontSize(12)
        .fontColor('#B8FFFFFF')
        .lineHeight(18)
        .width('100%')
      Text($r('app.string.snap_cockpit_tip_color'))
        .fontSize(12)
        .fontColor('#B8FFFFFF')
        .lineHeight(18)
        .width('100%')
      Text($r('app.string.snap_cockpit_tip_offline'))
        .fontSize(12)
        .fontColor(D.cameraBrand)
        .lineHeight(18)
        .width('100%')
    }
    .padding(16)
    .width('100%')
    .backgroundColor(D.cameraGlass)
    .borderRadius(D.cardRadius)
    .border({ width: 0.5, color: D.cameraGlassBorder })
  }

  @Builder
  cameraPlaceholder() {
    Column({ space: 14 }) {
      Stack() {
        Column()
          .width(this.isCompactOuter() ? 56 : 76)
          .height(this.isCompactOuter() ? 56 : 76)
          .borderRadius(this.isCompactOuter() ? 28 : 38)
          .backgroundColor('#1F2BD468')
        Image($r('app.media.snap'))
          .width(this.isCompactOuter() ? 28 : 36)
          .height(this.isCompactOuter() ? 28 : 36)
          .fillColor(D.cameraBrand)
      }

      if (this.state === PreviewState.Starting) {
        LoadingProgress().color(D.cameraBrand).width(40).height(40)
      } else {
        Text($r('app.string.snap_title'))
          .fontSize(this.isCompactOuter() ? 18 : 22)
          .fontWeight(FontWeight.Bold)
          .fontColor('#FFFFFF')
        Text(this.message())
          .fontSize(this.isCompactOuter() ? 12 : 14)
          .fontColor('#B8FFFFFF')
          .textAlign(TextAlign.Center)
          .lineHeight(20)
          .constraintSize({ maxWidth: 320 })

        Column({ space: 10 }) {
          Button($r('app.string.enable_camera'))
            .width('100%')
            .constraintSize({ minHeight: D.touch })
            .padding({ top: 10, bottom: 10, left: 16, right: 16 })
            .fontSize(15)
            .fontWeight(600)
            .fontColor(D.cameraBrandOn)
            .backgroundColor(D.cameraBrand)
            .borderRadius(D.pill)
            .onClick(() => {
              this.permissionPrompted = true
              this.enable(true)
            })

          Button($r('app.string.manual_search'))
            .width('100%')
            .constraintSize({ minHeight: D.touch })
            .padding({ top: 10, bottom: 10, left: 16, right: 16 })
            .fontSize(15)
            .fontWeight(FontWeight.Medium)
            .fontColor('#FFFFFF')
            .backgroundColor(D.cameraGlass)
            .borderRadius(D.pill)
            .border({ width: 0.5, color: D.cameraGlassBorder })
            .onClick(() => this.manual())
        }
        .width('100%')
        .constraintSize({ maxWidth: 300 })
        .margin({ top: 4 })
      }
    }
    .width('100%')
    .height(this.isHoverMode() ? 'auto' : '100%')
    .padding(this.isCompactOuter() ? 16 : 24)
    .justifyContent(FlexAlign.Center)
    .alignItems(HorizontalAlign.Center)
    .backgroundColor('#0D1114')
  }

  build() {
    // Single root Stack guarantees ONE persistent XComponent across fold/unfold/rotation/hover transitions.
    Stack({ alignContent: Alignment.TopStart }) {
      // 1. Persistent Camera Surface (NEVER unmounted when switching portrait <-> split <-> hover!)
      Stack() {
        XComponent({ id: 'filamentPreview', type: XComponentType.SURFACE, controller: this.surface })
          .width('100%')
          .height('100%')
          .onLoad(() => {
            this.activeSurfaceId = this.surface.getXComponentSurfaceId()
            this.surfaceReady = true
            this.tryAutoStart()
          })
          .onDestroy(() => {
            const currentId = this.surface.getXComponentSurfaceId()
            if (!this.activeSurfaceId || currentId === this.activeSurfaceId) {
              this.surfaceReady = false
              this.activeSurfaceId = ''
              this.stop()
            }
          })
          .onAreaChange((_oldArea: Area, newArea: Area) => {
            const w = Number(newArea.width)
            const h = Number(newArea.height)
            if (w > 0 && h > 0) {
              this.surfaceWidthVp = w
              this.surfaceHeightVp = h
              this.syncSurfaceAspectRect()
            }
          })
          .onClick(() => {
            if (!this.isHoverMode() && this.state === PreviewState.Ready) {
              this.camera.focusCenter()
              this.sample(false)
            }
          })

        if (this.state === PreviewState.Ready && (this.hover()?.upperEnd ?? 144) >= 144) {
          this.reticleOverlay()
        } else if (!this.isHoverMode()) {
          this.cameraPlaceholder()
        }
      }
      .width(this.isSplitMode() ? this.splitCameraWidthVp() : '100%')
      .height(this.hover()?.upperEnd ?? '100%')
      .enabled(!this.isHoverMode())
      .hitTestBehavior(this.isHoverMode() ? HitTestMode.None : HitTestMode.Default)
      .clip(true)
      .backgroundColor('#000000')

      // 2. Subtle vertical scrim gradients only in full-bleed portrait overlay mode
      if (!this.isSplitMode() && !this.isHoverMode() && this.state === PreviewState.Ready) {
        Column()
          .width('100%')
          .height(150)
          .position({ x: 0, y: 0 })
          .linearGradient({
            direction: GradientDirection.Bottom,
            colors: [['#B8000000', 0.0], ['#00000000', 1.0]]
          })
          .hitTestBehavior(HitTestMode.None)

        Column()
          .width('100%')
          .height(260)
          .position({ x: 0, y: '100%' })
          .translate({ y: -260 })
          .linearGradient({
            direction: GradientDirection.Top,
            colors: [['#DE000000', 0.0], ['#00000000', 1.0]]
          })
          .hitTestBehavior(HitTestMode.None)
      }

      // 3. Adaptive HUD + Controls Dock (Hover split / Foldable-Landscape split / Full-bleed portrait overlay)
      if (this.isHoverMode()) {
        Scroll() {
          Column({ space: 10 }) {
            this.topHudBar(false, false)
            this.diagnosticBanners()
            if (this.state === PreviewState.Ready) {
              this.controlsDock()
            } else {
              this.cameraPlaceholder()
            }
          }
          .width('100%')
          .padding({
            left: 16 + this.layout.safeLeftVp,
            right: 16 + this.layout.safeRightVp,
            top: 12,
            bottom: 16 + (useSideRailTabs(this.layout.metrics) ? this.layout.safeBottomVp : 0)
          })
        }
        .width('100%')
        .height(this.hover()?.interactionHeight ?? 0)
        .position({ x: 0, y: this.hover()?.interactionTop ?? 0 })
        .clip(true)
        .backgroundColor('#0E1012')
        .border({ width: { top: 0.5 }, color: '#26FFFFFF' })
        .scrollBar(BarState.Off)
        .edgeEffect(EdgeEffect.Spring)
      } else if (this.isSplitMode()) {
        // Shift Layout (挪移布局) for md/lg/xl foldables, Pura X wide-fold, Mate XT, tablets & landscape
        Scroll() {
          Column() {
            this.topHudBar(true)
            Blank().layoutWeight(1)
            if (this.state === PreviewState.Ready) {
              Column() {
                this.controlsDock()
              }
              .width('100%')
              .padding({
                left: 14,
                right: 14 + this.layout.safeRightVp,
                top: 12,
                bottom: 16 + (useSideRailTabs(this.layout.metrics) ? this.layout.safeBottomVp : 0)
              })
            } else {
              Column() {
                this.cockpitIdleTips()
              }
              .width('100%')
              .padding({
                left: 14,
                right: 14 + this.layout.safeRightVp,
                top: 12,
                bottom: 20 + (useSideRailTabs(this.layout.metrics) ? this.layout.safeBottomVp : 0)
              })
            }
          }
          .width('100%')
          .constraintSize({ minHeight: '100%' })
        }
        .width(this.cockpitWidthVp())
        .height('100%')
        .position({ x: this.splitCameraWidthVp() + 1, y: 0 })
        .backgroundColor('#0E1012')
        .border({ width: { left: 0.5 }, color: '#26FFFFFF' })
        .scrollBar(BarState.Off)
        .edgeEffect(EdgeEffect.Spring)
      } else {
        // Full-bleed vertical immersive overlay for xs flip-outer & sm straight/wide-straight phones
        Column() {
          this.topHudBar(true)
          Blank().hitTestBehavior(HitTestMode.None)
          if (this.state === PreviewState.Ready) {
            Column() {
              this.controlsDock()
            }
            .width('100%')
            .padding({
              left: (this.isCompactOuter() ? 10 : 16) + this.layout.safeLeftVp,
              right: (this.isCompactOuter() ? 10 : 16) + this.layout.safeRightVp,
              bottom: this.isCompactOuter() ? 10 : 16
            })
          }
        }
        .width('100%')
        .height('100%')
        .hitTestBehavior(HitTestMode.Transparent)
      }
    }
    .width('100%')
    .height('100%')
    .backgroundColor('#000000')
    .onAreaChange((_oldArea: Area, newArea: Area) => {
      const w = Number(newArea.width)
      const h = Number(newArea.height)
      if (w > 0 && h > 0) {
        this.containerLeftVp = Number(newArea.globalPosition.x)
        this.containerTopVp = Number(newArea.globalPosition.y)
        this.containerWidthVp = w
        this.containerHeightVp = h
      }
    })
  }
}
