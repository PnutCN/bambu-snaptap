// SPDX-License-Identifier: GPL-3.0-or-later
import { abilityAccessCtrl, bundleManager, common } from '@kit.AbilityKit'
import { CameraPreview, centerRgb, CoreVisionOcrService, OcrStatus } from '../vision/CoreVisionOcrService'
import { HarmonyDesignTokens as D } from '../theme/HarmonyDesignTokens'
import {
  computeCameraSurfaceRect,
  resolveHoverLayout,
  resolvePaneBudget, resolveSnapStudioLayout,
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
  TagChipFamily, VariantCapacity,
  UiServices
} from './UiModels'
import { FrameClock, LiveMatches, LiveRow } from '../domain/LiveMatches'
import { rgbToLab } from '../domain/ColorMath'
import { OcrSignals, StickyOcrAccumulator, StickyToken } from '../domain/OcrNormalizer'
import { protocol } from './Ecosystems'
import { FilamentSwatch } from './SwatchView'
import { localizedName, CircularIconBtn, isZhLocale } from './Shared'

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
  @Param capacities: Map<string, VariantCapacity> = new Map<string, VariantCapacity>()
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
  @Local private ocrChecked: boolean = false
  @Local private ocrUnsupported: boolean = false
  @Local private ocrTokens: StickyToken[] = []
  @Local private live: LiveMatches = new LiveMatches()
  @Local private locked: boolean = false
  @Param more: boolean = false
  @Event setMore: (open: boolean) => void = () => {}
  @Local private childW: number = 0
  @Local private childH: number = 0
  private clock: FrameClock = new FrameClock()
  private aligned: boolean = false
  private openingRevision: number = -1
  private failures: number = 0
  private warmUntil: number = 0
  private pressTimer: number = -1
  @Local private busy: boolean = false
  @Local private containerWidthVp: number = 0
  @Local private containerHeightVp: number = 0

  private surface: XComponentController = new XComponentController()
  private camera: CameraPreview = new CameraPreview()
  private ocr: CoreVisionOcrService = new CoreVisionOcrService()
  private ocrAcc: StickyOcrAccumulator = new StickyOcrAccumulator(6)
  private timer: number = -1
  private generation: number = 0
  private pending: Promise<void> = Promise.resolve()
  private surfaceReady: boolean = false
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

  @Monitor('paused', 'ecosystem')
  onPausedChanged(): void {
    this.clock.invalidate()
    this.busy = false
    if (this.active && !this.paused && this.state === PreviewState.Ready) {
      this.sample(false)
    }
  }

  @Monitor('layout.metrics')
  onLayoutOrientationChanged(): void {
    if (this.more && this.isHoverMode()) this.setMore(false)
    if (this.state === PreviewState.Ready) {
      this.clock.invalidate()
      this.busy = false
      const ctx = this.getUIContext().getHostContext() as common.UIAbilityContext | undefined
      if (ctx && this.camera.lensChanged(ctx)) {
        this.stop()
        this.tryAutoStart()
        return
      }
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

  private netHeight(): number {
    return this.containerHeightVp - this.layout.safeTopVp -
      (useSideRailTabs(this.layout.metrics) ? this.layout.safeBottomVp : 0)
  }

  private snapBudget(): PaneBudget {
    return resolvePaneBudget('Snap', this.layout.metrics, this.netHeight())
  }

  private mode(): string {
    return resolveSnapStudioLayout(this.layout.metrics, this.netHeight(), this.isHoverMode())
  }

  private isSplitMode(): boolean {
    return this.state === PreviewState.Ready && this.mode() === 'ExpandedWide'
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
    this.clock.invalidate()
    this.aligned = false
    this.locked = false
    this.setMore(false)
    this.live.clear()
    this.rgb = []
    this.ocrAcc.reset()
    this.ocrOnly = false
    this.ocrTokens = []
    this.secondRgb = []
    this.hasFlash = false
    this.failures = 0
    clearTimeout(this.pressTimer)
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
      this.aligned = this.camera.syncPreviewRotation()
      if (!this.aligned) {
        this.live.clear()
        return
      }
      const rect = computeCameraSurfaceRect(containerW, containerH, stream.width, stream.height, this.camera.previewRotation())
      if (!rect) return
      this.surface.setXComponentSurfaceRect({ surfaceWidth: rect.surfaceWidth, surfaceHeight: rect.surfaceHeight })
      const actual = this.surface.getXComponentSurfaceRect()
      // When clamped, make the child the requested size. Only its clipped parent is measured.
      const clamped = actual.surfaceWidth !== rect.surfaceWidth || actual.surfaceHeight !== rect.surfaceHeight
      this.childW = clamped || this.childW > 0 ? uiContext.px2vp(rect.surfaceWidth) : 0
      this.childH = clamped || this.childH > 0 ? uiContext.px2vp(rect.surfaceHeight) : 0
    } catch {
      this.aligned = false
      this.live.clear()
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
      this.pending = this.pending.then(async () => {
        if (token !== this.generation || !this.active) {
          return
        }
        this.openingRevision = this.layout.metrics.layoutRevision
        const ok = await this.camera.start(hostContext, id, this.isHoverMode() ? this.effectiveWidthVp() :
          this.snapBudget().left, this.hover()?.upperEnd ?? (this.containerHeightVp || this.layout.winHeightVp))
        if (token === this.generation) {
          if (this.openingRevision !== this.layout.metrics.layoutRevision && (!ok || this.camera.lensChanged(hostContext))) {
            this.stop()
            this.tryAutoStart()
            return
          }
          this.state = ok ? PreviewState.Ready : PreviewState.Unavailable
          this.hasFlash = ok ? this.camera.hasFlash() : false
          if (ok) {
            // Cold camera startup may have no queued surface buffer for the first few ticks.
            this.warmUntil = Date.now() + 6000
            this.ocrChecked = false
            this.ocrUnsupported = false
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

  private runMatcher(): MatchCandidate[] {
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
        topK: 6
      }).candidates
    }
    if (primaryLab && UiServices.match) {
      return UiServices.match(primaryLab, text).slice(0, 6)
    }
    return []
  }

  private snapshot(candidates: MatchCandidate[]): SnapFrozenPayload {
    return {
      candidates: candidates,
      status: this.ocrUnsupported ? OcrStatus.Unsupported : this.ocrTokens.length ? OcrStatus.Text : OcrStatus.Empty,
      primaryHex: this.hex(this.rgb), secondaryHex: this.hex(this.secondRgb),
      primaryLab: rgbToLab(this.rgb[0], this.rgb[1], this.rgb[2]),
      secondaryLab: this.secondRgb.length === 3 ? rgbToLab(this.secondRgb[0], this.secondRgb[1], this.secondRgb[2]) : undefined,
      ocrText: this.ocrAcc.summaryText(isZhLocale()),
      ocrSignals: this.ocrAcc.hasActiveContent() ? this.ocrAcc.buildSignals() : undefined,
      ocrOnly: this.ocrOnly, pills: this.ocrTokens.map((t: StickyToken) => this.pillDisplayLabel(t))
    }
  }

  private sample(capture: boolean): void {
    if (this.state !== PreviewState.Ready || !this.active || this.paused || this.busy ||
      (!capture && this.locked)) return
    if (capture && this.locked && this.live.rows.length) {
      this.matches(this.snapshot(this.live.rows.map((row: LiveRow) => row.match)))
      return
    }
    if (!this.aligned) this.syncSurfaceAspectRect()
    if (!this.aligned) return
    const ticket = this.clock.begin(Date.now(), capture)
    if (!ticket) return
    this.busy = capture
    const token = this.generation
    const shouldOcr = !this.ocrUnsupported && ticket.ocr
    this.pending = this.pending.then(async () => {
      if (!this.clock.valid(ticket)) return
      const ui = this.getUIContext()
      const frame = await this.camera.frame(ui.vp2px(this.surfaceWidthVp), ui.vp2px(this.surfaceHeightVp), shouldOcr)
      try {
        if (!this.clock.valid(ticket)) return
        const rgb = await centerRgb(frame)
        if (!this.clock.valid(ticket)) return
        if (shouldOcr) {
          const label = await this.ocr.recognizeFromPixelMap(frame)
          if (!this.clock.valid(ticket)) return
          this.ocrChecked = true
          if (label.status === OcrStatus.Unsupported) {
            this.ocrUnsupported = true
            this.ocrOnly = false
          } else if (label.text) this.latchOcrText(label.text)
        }
        this.rgb = [rgb.r, rgb.g, rgb.b]
        this.warmUntil = 0
        this.failures = 0
        const ranked = this.runMatcher()
        this.live.publish(ranked, Date.now(), capture)
        if (capture) this.matches(this.snapshot(ranked))
      } finally {
        await frame.release()
      }
    }).catch(() => {
      if (!this.clock.valid(ticket)) return
      this.live.clear()
      this.rgb = []
      if (capture || (Date.now() > this.warmUntil && ++this.failures >= 3)) {
        this.stop()
        this.state = PreviewState.Unavailable
      }
    }).finally(() => {
      const next = this.clock.finish(ticket)
      if (token === this.generation) this.busy = false
      if (next) this.sample(true)
    })
  }

  private rerank(): void {
    this.clock.invalidate()
    if (this.rgb.length === 3) this.live.publish(this.runMatcher(), Date.now(), true)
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
    this.rerank()
  }

  private toggleOcrOnly(): void {
    if (this.ocrUnsupported) {
      return
    }
    this.ocrOnly = !this.ocrOnly
    this.rerank()
  }

  private resetSignals(): void {
    this.secondRgb = []
    this.ocrAcc.reset()
    this.ocrTokens = []
    this.ocrOnly = false
    this.rerank()
  }

  private dismissToken(tokenId: string): void {
    if (this.ocrAcc.dismiss(tokenId)) {
      this.ocrTokens = this.ocrAcc.visibleTokens()
      this.rerank()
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


      if (this.showReadout() && !this.isHoverMode() && this.ocrOnly) {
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
      } else if (this.showReadout() && this.rgb.length === 3) {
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
    .constraintSize({ maxWidth: 420 })
    .padding(this.isCompactOuter() ? 16 : 24)
    .justifyContent(FlexAlign.Center)
    .alignItems(HorizontalAlign.Center)
    .backgroundColor('#0D1114')
  }

  private showReadout(): boolean {
    return this.mode() !== 'SmallSquare' && this.mode() !== 'ShortLandscape' &&
      (this.isHoverMode() ? (this.hover()?.upperEnd ?? 0) >= 194 :
        this.netHeight() >= (this.isSplitMode() ? 400 : 548))
  }

  private selectRow(row: LiveRow): void {
    const selected = this.live.take(row.id, this.ecosystem)
    if (!selected || this.state !== PreviewState.Ready || this.busy || this.paused) return
    this.setMore(false)
    this.quickWrite(selected.variant)
  }

  private bindRow(row: LiveRow, event: TouchEvent): void {
    clearTimeout(this.pressTimer)
    if (event.type === TouchType.Down) this.live.bind(row.id, this.ecosystem)
    if (event.type === TouchType.Cancel) this.live.cancelPress()
    if (event.type === TouchType.Up) this.pressTimer = setTimeout(() => this.live.cancelPress(), 250)
  }

  private reviewOnly(row: LiveRow): boolean {
    return this.ecosystem === Eco.SNAPMAKER_U1 || (this.ecosystem === Eco.AMS_COMPATIBLE &&
      (!row.match.variant.isWritable || this.capacities.get(row.id)?.maxNewSingleTagSpools === 0))
  }

  @Builder
  matchRow(row: LiveRow, action: boolean) {
    Row({ space: 9 }) {
      FilamentSwatch({ colorsHex: row.match.variant.colorHexes, finish: row.match.variant.finish,
        colorType: row.match.variant.colorType, alphaValue: row.match.variant.alpha, boxSize: 38, cornerRadius: 10 })
      Column({ space: 3 }) {
        Text(localizedName(row.match.variant)).fontColor('#FFFFFF').fontWeight(600).fontSize(14)
          .maxLines(1).textOverflow({ overflow: TextOverflow.Ellipsis }).width('100%')
        Text(row.match.variant.material + ' · ' + row.match.scorePercent + '%' +
          (row.match.deltaE === null ? '' : ' · ΔE ' + row.match.deltaE.toFixed(1)))
          .fontSize(11).fontColor('#C7D1DB').maxLines(1).textOverflow({ overflow: TextOverflow.Ellipsis })
          .width('100%').fontFeature(D.tabularFeature)
      }.layoutWeight(1).alignItems(HorizontalAlign.Start)
      if (action) {
        Text(this.reviewOnly(row) ? $r('app.string.action_view') : $r('app.string.action_write'))
          .fontSize(13).fontWeight(600).fontColor(D.cameraBrand).padding(10).borderRadius(D.pill)
          .backgroundColor('#2039DA89')
      }
    }
    .width('100%').height(68).padding(10).borderRadius(14).backgroundColor('#EB24292F')
    .border({ width: 0.5, color: D.cameraGlassBorder }).focusable(true).accessibilityGroup(true)
    .onTouch((event: TouchEvent) => this.bindRow(row, event))
    .onFocus(() => { this.live.focused = true }).onBlur(() => { this.live.focused = false })
    .onClick(() => this.selectRow(row))
  }

  @Builder
  matchList(limit: number, studio: boolean) {
    if (this.live.rows.length > 0) {
      List({ space: 8 }) {
        ForEach(this.live.rows.slice(0, limit), (row: LiveRow) => {
          ListItem() { this.matchRow(row, studio) }
        }, (row: LiveRow) => row.id)
      }.layoutWeight(1).width('100%').onScrollStart(() => { this.live.scrolling = true })
        .onScrollStop(() => { this.live.scrolling = false })
    } else {
      Column({ space: 12 }) {
        Text($r('app.string.snap_hint')).fontSize(14).fontColor('#DDE4EB').textAlign(TextAlign.Center)
        Button($r('app.string.snap_browse_catalog')).onClick(() => this.manual())
      }.layoutWeight(1).justifyContent(FlexAlign.Center)
    }
  }

  @Builder
  shutter() {
    Stack() {
      if (this.busy) {
        LoadingProgress().color(D.cameraBrandOn).width(22).height(22)
      } else {
        Text($r('app.string.snap_shutter_short')).fontSize(13).fontWeight(700).fontColor(D.cameraBrandOn)
      }
    }.width(62).height(62).borderRadius(31).backgroundColor(D.cameraBrand)
      .border({ width: 3, color: '#FFFFFF' }).accessibilityText($r('app.string.shutter'))
      .onClick(() => { this.setMore(false); this.sample(true) })
  }

  @Builder
  tools() {
    Scroll() {
      Row({ space: 8 }) {
        SnapToolPill({ icon: $r('app.media.dual_color'), active: this.secondRgb.length === 3,
          dotHex: this.hex(this.secondRgb), onTap: () => this.toggleSecondColor(),
          label: this.secondRgb.length ? $r('app.string.snap_second_color_set') : $r('app.string.snap_second_color_add') })
        if (this.hasFlash) {
          SnapToolPill({ icon: this.torchOn ? $r('app.media.torch_on') : $r('app.media.torch_off'),
            active: this.torchOn, onTap: () => this.toggleTorch(),
            label: this.torchOn ? $r('app.string.snap_torch_on') : $r('app.string.snap_torch_off') })
        }
        if (!this.ocrUnsupported) {
          SnapToolPill({ icon: $r('app.media.text_only'), active: this.ocrOnly, onTap: () => this.toggleOcrOnly(),
            label: this.ocrOnly ? $r('app.string.snap_text_only_on') : $r('app.string.snap_text_only_off') })
        }
        SnapToolPill({ icon: $r('app.media.refresh'), label: $r('app.string.snap_reset'), onTap: () => this.resetSignals() })
      }.height(48)
    }.width('100%').scrollable(ScrollDirection.Horizontal).scrollBar(BarState.Off)
  }

  @Builder
  actions() {
    Row({ space: 10 }) {
      Column() { this.tools() }.layoutWeight(1)
      this.shutter()
      if (this.mode() === 'SquareFold' || this.isSplitMode()) {
        Button($r('app.string.snap_all')).height(44).fontSize(13).backgroundColor(D.cameraGlassStrong)
          .onClick(() => this.sample(true))
      }
      SnapSideAction({ icon: $r('app.media.catalog'), label: $r('app.string.snap_browse_catalog'),
        compact: true, onTap: () => this.manual() })
    }.width('100%')
  }

  @Builder
  dock() {
    Column({ space: 12 }) {
      if (this.live.rows.length && !this.isSplitMode()) {
        Row({ space: 10 }) {
          ForEach(this.live.rows.slice(0, this.mode() === 'SquareFold' ? 3 : 1), (row: LiveRow) => {
            Column() { this.matchRow(row, false) }.layoutWeight(1)
          }, (row: LiveRow) => row.id)
        }.width('100%')
      }
      this.actions()
    }
    .padding({ left: 14 + this.layout.safeLeftVp, right: 14 + (this.isSplitMode() ? 0 : this.layout.safeRightVp),
      bottom: 12 + (useSideRailTabs(this.layout.metrics) ? this.layout.safeBottomVp : 0), top: 12 })
    .width('100%').linearGradient({ direction: GradientDirection.Top, colors: [['#E6121417', 0], ['#00121417', 1]] })
  }

  @Builder
  studio() {
    Column({ space: 12 }) {
      Row({ space: 6 }) {
        Text(this.locked ? $r('app.string.snap_locked') : $r('app.string.snap_live'))
          .fontColor('#FFFFFF').fontWeight(700).fontSize(18).layoutWeight(1)
        Button(this.locked ? $r('app.string.snap_live') : $r('app.string.shutter'))
          .backgroundColor(D.cameraBrand).fontColor(D.cameraBrandOn).fontSize(13)
          .enabled(this.live.rows.length > 0 || this.locked)
          .onClick(() => {
            this.clock.invalidate()
            this.busy = false
            this.locked = !this.locked
            if (!this.locked) this.sample(false)
          })
      }.width('100%')
      Row({ space: 8 }) {
        ForEach([this.hex(this.rgb), this.hex(this.secondRgb)].filter((hex: string) => !!hex), (hex: string) => {
          Row({ space: 6 }) {
            Column().width(22).height(22).backgroundColor(hex).borderRadius(7)
            Text(hex).fontFamily('monospace').fontSize(12).fontColor('#E9F1F5')
          }
        }, (hex: string, i: number) => i + hex)
        Blank()
        Text((this.hardware === HardwareState.Unknown ? 'NFC …' : this.hasNfcBanner() ? 'NFC –' : 'NFC ✓') +
          (this.ocrUnsupported ? ' · OCR –' : this.ocrChecked ? ' · OCR ✓' : ' · OCR …'))
          .fontSize(11).fontColor('#C7D1DB').backgroundColor('#252A31').padding(6).borderRadius(8)
      }.width('100%')
      this.topHudBar(false, false)
      this.matchList(5, true)
    }.width(this.cockpitWidthVp()).height('100%').backgroundColor('#121417')
      .padding({ top: this.layout.safeTopVp + 14, bottom: 12 + this.layout.safeBottomVp,
        left: 14, right: 14 + this.layout.safeRightVp }).position({ x: this.splitCameraWidthVp() + 1, y: 0 })
  }

  @Builder
  lowerControls() {
    Scroll() {
      Column({ space: 10 }) {
        this.topHudBar(false, false)
        this.tools()
        Row({ space: 12 }) {
          this.shutter()
          SnapSideAction({ icon: $r('app.media.catalog'), label: $r('app.string.snap_browse_catalog'),
            onTap: () => { this.setMore(false); this.manual() } })
        }
        Button($r('app.string.snap_all'))
          .height(40)
          .padding({ left: 18, right: 18 })
          .fontSize(13)
          .fontWeight(FontWeight.Medium)
          .fontColor('#FFFFFF')
          .backgroundColor(D.cameraGlassStrong)
          .borderRadius(D.pill)
          .border({ width: 0.5, color: D.cameraGlassBorder })
          .onClick(() => { this.setMore(false); this.sample(true) })
        if (!this.hover()?.twoColumns) {
          this.diagnosticBanners()
          ForEach(this.live.rows.slice(0, 3), (row: LiveRow) => {
            this.matchRow(row, false)
          }, (row: LiveRow) => row.id)
        }
      }.width('100%').padding(8)
    }.layoutWeight(1).height('100%').onScrollStart(() => { this.live.scrolling = true })
      .onScrollStop(() => { this.live.scrolling = false })
  }

  @Builder
  smallOverlay() {
    Column() {
      Text(this.live.rows.length ? localizedName(this.live.rows[0].match.variant) + ' · ' +
        this.live.rows[0].match.scorePercent + '%' : $r('app.string.snap_hint'))
        .fontSize(13).fontWeight(600).fontColor('#FFFFFF').maxLines(1)
        .padding({ left: 14, right: 14, top: 8, bottom: 8 }).backgroundColor(D.cameraGlassStrong)
        .borderRadius(D.pill).onClick(() => this.sample(true))
      Blank()
      Row({ space: 20 }) {
        this.shutter()
        Button($r('app.string.snap_more')).backgroundColor(D.cameraGlassStrong).onClick(() => { this.setMore(true) })
      }
    }.width('100%').height('100%').padding({ top: this.layout.safeTopVp + 4, bottom: 6, left: 8, right: 8 })
      .hitTestBehavior(HitTestMode.Transparent)
  }

  @Builder
  landscapeOverlay() {
    Row({ space: 10 }) {
      Column() {
        this.topHudBar(false, false)
        Blank()
        Row({ space: 8 }) {
          if (this.live.rows.length) {
            Column() { this.matchRow(this.live.rows[0], false) }.layoutWeight(1)
          }
          Button($r('app.string.snap_more')).backgroundColor(D.cameraGlassStrong).onClick(() => { this.setMore(true) })
        }.width('100%')
      }.layoutWeight(1).height('100%')
      this.shutter()
    }.width('100%').height('100%').hitTestBehavior(HitTestMode.Transparent)
      .padding({ right: 16 + this.layout.safeRightVp, left: 14 + this.layout.safeLeftVp,
        top: this.layout.safeTopVp, bottom: 8 + (useSideRailTabs(this.layout.metrics) ? this.layout.safeBottomVp : 0) })
  }

  build() {
    Stack({ alignContent: Alignment.TopStart }) {
      Stack({ alignContent: Alignment.Center }) {
        XComponent({ id: 'filamentPreview', type: XComponentType.SURFACE, controller: this.surface })
          .width(this.childW || '100%').height(this.childH || '100%')
          .onLoad(() => {
            this.surfaceReady = true
            this.tryAutoStart()
          })
          .onDestroy(() => {
            this.surfaceReady = false
            this.stop()
          })
        if (this.state === PreviewState.Ready && (this.hover()?.upperEnd ?? 144) >= 144) {
          this.reticleOverlay()
        }
      }
      .width(this.isSplitMode() ? this.splitCameraWidthVp() : '100%')
      .height(this.hover()?.upperEnd ?? '100%')
      .hitTestBehavior(this.isHoverMode() ? HitTestMode.None : HitTestMode.Default).clip(true)
      .accessibilityLevel(this.isHoverMode() ? 'no-hide-descendants' : 'auto')
      .onClick(() => {
        if (!this.isHoverMode() && this.state === PreviewState.Ready) {
          this.camera.focusCenter()
          this.sample(false)
        }
      })
      .onAreaChange((_old: Area, area: Area) => {
        const w = Number(area.width)
        const h = Number(area.height)
        if (w > 0 && h > 0 && (w !== this.surfaceWidthVp || h !== this.surfaceHeightVp)) {
          this.surfaceWidthVp = w
          this.surfaceHeightVp = h
          this.clock.invalidate()
          this.busy = false
          this.syncSurfaceAspectRect()
        }
      })

      if (this.state !== PreviewState.Ready) {
        Scroll() {
          Column() {
            this.cameraPlaceholder()
            Row({ space: 10 }) {
              Button(protocol(this.ecosystem).badge).onClick(() => this.chooseEcosystem())
              Button($r('app.string.settings')).onClick(() => this.openSettings())
            }
          }.width('100%').padding({ top: this.isHoverMode() ? 0 : this.layout.safeTopVp, bottom: 16 })
        }.width('100%').height(this.hover()?.interactionHeight ?? '100%')
          .position({ x: 0, y: this.hover()?.interactionTop ?? 0 }).backgroundColor('#0D1114').clip(true)
      } else if (this.isHoverMode()) {
        Row({ space: 8 }) {
          if (this.hover()?.twoColumns) {
            Column({ space: 6 }) {
              this.diagnosticBanners()
              this.matchList(3, false)
            }.width('45%').height('100%').padding(8)
          }
          this.lowerControls()
        }.width('100%').height(this.hover()?.interactionHeight ?? 0)
          .padding({ left: this.layout.safeLeftVp, right: this.layout.safeRightVp,
            bottom: useSideRailTabs(this.layout.metrics) ? this.layout.safeBottomVp : 0 })
          .position({ x: 0, y: this.hover()?.interactionTop ?? 0 }).clip(true).backgroundColor('#121417')
      } else if (this.mode() === 'SmallSquare') {
        this.smallOverlay()
      } else if (this.mode() === 'ShortLandscape') {
        this.landscapeOverlay()
      } else {
        Column() {
          if (!this.isSplitMode()) this.topHudBar(true, this.netHeight() > 600)
          Blank()
          this.dock()
        }.width(this.isSplitMode() ? this.splitCameraWidthVp() : '100%').height('100%')
          .hitTestBehavior(HitTestMode.Transparent)
        if (this.isSplitMode()) this.studio()
      }
      if (this.more && !this.isHoverMode() && this.state === PreviewState.Ready) {
        Column() {
          Row() {
            Text($r('app.string.snap_more')).fontColor('#FFFFFF').fontSize(18).fontWeight(700)
            Blank()
            Button($r('app.string.close')).backgroundColor(D.cameraGlass).onClick(() => { this.setMore(false) })
          }.width('100%').padding({ left: 16, right: 16 })
          this.lowerControls()
        }.width('100%').height('100%').padding({ top: this.layout.safeTopVp }).backgroundColor('#F5121417')
          .hitTestBehavior(HitTestMode.Block)
      }
    }
    .width('100%').height('100%').backgroundColor('#121417')
    .onAreaChange((_old: Area, area: Area) => {
      if (Number(area.width) > 0 && Number(area.height) > 0) {
        this.containerLeftVp = Number(area.globalPosition.x)
        this.containerTopVp = Number(area.globalPosition.y)
        this.containerWidthVp = Number(area.width)
        this.containerHeightVp = Number(area.height)
      }
    })
  }
}
