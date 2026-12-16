// SPDX-License-Identifier: GPL-3.0-or-later
import { image } from '@kit.ImageKit'
import { abilityAccessCtrl, bundleManager, common } from '@kit.AbilityKit'
import { CameraPreview, centerRgb, CoreVisionOcrService, OcrStatus } from '../vision/CoreVisionOcrService'
import { HarmonyDesignTokens as D } from '../theme/HarmonyDesignTokens'
import { computeCameraSurfaceRect, hasSquareMatte, useSideRailTabs } from '../theme/BreakpointSystem'
import { resolveStudioLayout, StudioLayout, wholeCandidatePage } from '../theme/StudioLayout'
import { connectWindowLayout, WindowLayoutState } from '../theme/WindowLayoutStore'
import {
  FilamentVariant,
  HardwareState,
  LabColor,
  MatchCandidate,
  PrinterEcosystem as Eco,
  UiServices
} from './UiModels'
import { FrameClock, LiveMatches, LiveRow } from '../domain/LiveMatches'
import { rgbToLab } from '../domain/ColorMath'
import { OcrSignals, StickyOcrAccumulator, StickyToken } from '../domain/OcrNormalizer'
import { FilamentVisual, SwatchDot } from './SwatchView'
import { hardwareStatus } from './StudioPresentation'
import { CameraIntro, CaptureDock, OpticalReticle, SnapHud } from './SnapControls'
import { Glyph, StudioGlyph } from './StudioGlyph'
import { localizedName, isZhLocale } from './Shared'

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
export struct SnapTab {
  @Param active: boolean = false
  @Param resumeLabel: ResourceStr = ''
  @Event resume: () => void = () => {}
  @Event device: (colorOnly: boolean) => void = () => {}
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
  @Local private page: number = 0
  @Local private rowHeight: number = 64
  private pressInvalid: boolean = false
  @Local private aiming: boolean = false
  private hintTimer: number = -1
  private firstFrame: boolean = true
  private previousBest: string = ''
  @Param more: boolean = false
  @Event setMore: (open: boolean) => void = () => {}
  @Local private childW: number = 0
  @Local private childH: number = 0
  private clock: FrameClock = new FrameClock()
  private squareMatte: boolean = false
  private probes: number = 0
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

  @Monitor('paused', 'ecosystem', 'more', 'resumeLabel')
  onPausedChanged(): void {
    this.clock.invalidate()
    this.busy = false
    if (this.paused || this.more) {
      this.live.focused = false
      this.live.cancelPress()
      this.pressInvalid = true
    }
    if (this.active && !this.paused && this.state === PreviewState.Ready) {
      this.sample(false)
    }
  }

  @Monitor('layout.metrics')
  onLayoutOrientationChanged(): void {
    this.resetPage()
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

  @Local private containerLeftVp: number = 0
  @Local private containerTopVp: number = 0

  @Computed
  get studio(): StudioLayout {
    const m = this.layout.metrics
    const scale = UiServices.appearance.fontScale
    if (!this.containerWidthVp || !this.containerHeightVp) return resolveStudioLayout(m, undefined, scale)
    const top = Math.max(0, m.safeTopVp - this.containerTopVp)
    const leftPad = Math.max(0, m.safeLeftVp - this.containerLeftVp)
    const rail = useSideRailTabs(m) ? (scale > 1.15 ? 96 : 84) : 0
    const bottom = rail ? m.safeBottomVp : 0
    return resolveStudioLayout(m, {
      left: this.containerLeftVp + leftPad, top: this.containerTopVp + top,
      width: Math.max(1, this.containerWidthVp - leftPad - m.safeRightVp),
      height: Math.max(1, this.containerHeightVp - top - bottom)
    }, scale)
  }

  @Computed
  get safeX(): number { return Math.max(0, this.studio.content.left - this.containerLeftVp) }

  @Computed
  get safeY(): number { return Math.max(0, this.studio.content.top - this.containerTopVp) }

  @Computed
  get hudHeight(): number {
    return this.studio.mode === 'SmallSquare' || this.studio.mode === 'ShortLandscape' ? 40 : 48
  }

  @Computed
  get viewportX(): number {
    if (this.studio.hover) return this.safeX + (this.studio.singleSafePane ? 0 : 12)
    if (this.studio.mode === 'SmallSquare') return this.safeX + 8
    return this.safeX + this.studio.margin
  }

  @Computed
  get viewportY(): number {
    if (this.studio.hover) return this.studio.singleSafePane ? this.lowerY : this.safeY + 4
    if (this.studio.mode === 'SmallSquare') return this.safeY + 4
    return this.safeY + this.hudHeight + 8
  }

  @Computed
  get finderWidth(): number {
    if (this.studio.hover) return Math.max(1, this.studio.content.width - (this.studio.singleSafePane ? 0 : 24))
    if (this.studio.mode === 'SmallSquare') return Math.max(1, this.studio.content.width - 16)
    if (this.studio.sideDock) return Math.max(120, this.studio.content.width - 2 * this.studio.margin - 96)
    return Math.max(120, this.studio.content.width - 2 * this.studio.margin)
  }

  @Computed
  get finderHeight(): number {
    if (this.studio.hover) return Math.max(1, this.studio.singleSafePane ? this.lowerH : this.studio.previewHeight - 8)
    if (this.studio.mode === 'SmallSquare') return Math.max(1, this.studio.content.height - 8)
    const topReserved = this.hudHeight + 8
    const bottomReserved = this.studio.sideDock ? 8 : 92
    return Math.max(120, this.studio.content.height - topReserved - bottomReserved)
  }

  @Computed
  get viewportRadius(): number {
    if (this.studio.hover) return this.studio.singleSafePane ? 0 : 20
    return this.studio.mode === 'SmallSquare' ? 16 : D.groupRadius
  }

  @Computed
  get lowerH(): number { return this.studio.hover?.interactionHeight ?? this.studio.content.height }

  @Computed
  get lowerY(): number { return this.safeY + (this.studio.hover?.interactionTop ?? 0) }

  private resetPage(): void {
    this.page = 0
    this.live.scrolling = false
    this.live.focused = false
    this.pressInvalid = true
    this.live.cancelPress()
  }

  @Monitor('ecosystem', 'studio')
  onLayoutOrSelection(): void { this.resetPage() }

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
    this.squareMatte = false
    this.probes = 0
    clearTimeout(this.hintTimer)
    this.aiming = false
    this.firstFrame = true
    this.previousBest = ''
    this.resetPage()
    this.setMore(false)
    this.live.clear()
    this.rgb = []
    this.ocrAcc.reset()
    this.ocrOnly = false
    this.ocrUnsupported = false
    this.ocrChecked = false
    this.ocrTokens = []
    this.secondRgb = []
    this.hasFlash = false
    this.failures = 0
    clearTimeout(this.pressTimer)
    this.pending = this.pending.catch(() => {}).then(async () => {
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
      const previous = this.camera.previewRotation()
      this.aligned = this.camera.syncPreviewRotation()
      if (previous !== this.camera.previewRotation()) {
        this.squareMatte = false
        this.probes = 0
      }
      if (!this.aligned) {
        this.live.clear()
        return
      }
      const rect = computeCameraSurfaceRect(containerW, containerH, stream.width, stream.height, this.camera.previewRotation(), this.squareMatte)
      if (!rect) return
      this.surface.setXComponentSurfaceRect({ surfaceWidth: rect.surfaceWidth, surfaceHeight: rect.surfaceHeight })
      // Constrain neither axis to the window. The parent clips the centered overflow.
      this.childW = uiContext.px2vp(rect.surfaceWidth)
      this.childH = uiContext.px2vp(rect.surfaceHeight)
    } catch {
      this.aligned = false
      this.live.clear()
    }
  }

  private async enable(userInitiated: boolean): Promise<void> {
    if (!this.surfaceReady || !this.active || this.state === PreviewState.Starting || this.state === PreviewState.Ready) {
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
      if (!granted && !userInitiated) {
        this.state = PreviewState.Idle
        return
      }
      if (!granted) {
        this.permissionPrompted = true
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
        const ok = await this.camera.start(hostContext, id, this.finderWidth, this.finderHeight)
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
      this.pending = this.pending.catch(() => {})
      if (token === this.generation) {
        this.stop()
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

  // Probe a few lines only on startup/reorientation. No image or color information is retained.
  private async paddedFrame(frame: image.PixelMap): Promise<boolean> {
    try {
      const size = (await frame.getImageInfo()).size
      const horizontal = size.width > size.height
      const long = Math.max(size.width, size.height)
      const short = Math.min(size.width, size.height)
      if (long <= short) return false
      const line = new Uint8Array(long * 4)
      for (const fraction of [0.5, 0.25, 0.75]) {
        const offset = Math.floor(short * fraction)
        await frame.readPixels({
          pixels: line.buffer, offset: 0, stride: horizontal ? long * 4 : 4,
          region: { x: horizontal ? 0 : offset, y: horizontal ? offset : 0,
            size: { width: horizontal ? long : 1, height: horizontal ? 1 : long } }
        })
        if (!hasSquareMatte(line, short)) return false
      }
      return true
    } catch {
      return false
    }
  }

  private sample(capture: boolean): void {
    if (this.state !== PreviewState.Ready || !this.active || this.paused || this.busy || this.more ||
      this.resumeLabel !== '') return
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
        if (!shouldOcr && this.probes < 8) {
          const padded = await this.paddedFrame(frame)
          if (!this.clock.valid(ticket)) return
          this.probes++
          if (padded !== this.squareMatte) {
            this.squareMatte = padded
            this.syncSurfaceAspectRect()
          }
        }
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
        if (this.firstFrame) {
          this.firstFrame = false
          this.aiming = true
          this.hintTimer = setTimeout(() => { this.aiming = false }, 2400)
        }
        const best = ranked[0]?.variant.id ?? ''
        if (best && best === this.previousBest) this.aiming = false
        this.previousBest = best
        this.live.publish(ranked, Date.now(), capture)
        if (capture) this.matches(this.snapshot(ranked))
      } finally {
        await frame.release()
      }
    }).catch(() => {
      if (!this.clock.valid(ticket)) return
      this.resetPage()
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
    this.resetPage()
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
    this.rgb = []
    this.live.clear()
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

  private selectRow(row: LiveRow): void {
    if (this.pressInvalid || !this.active || this.more || this.resumeLabel !== '') return
    const selected = this.live.take(row.id, this.ecosystem)
    if (!selected || this.state !== PreviewState.Ready || this.busy || this.paused) return
    this.setMore(false)
    clearTimeout(this.pressTimer)
    this.quickWrite(selected.variant)
  }

  private bindRow(row: LiveRow, event: TouchEvent): void {
    clearTimeout(this.pressTimer)
    if (event.type === TouchType.Down) {
      this.pressInvalid = false
      this.live.bind(row.id, this.ecosystem)
    }
    if (event.type === TouchType.Cancel) {
      this.pressInvalid = true
      this.live.cancelPress()
    }
    if (event.type === TouchType.Up) this.pressTimer = setTimeout(() => { this.pressInvalid = true; this.live.cancelPress() }, 250)
  }

  @Builder
  hud() {
    SnapHud({ ecosystem: this.ecosystem, small: this.studio.mode === 'SmallSquare' || this.studio.singleSafePane, solid: !!this.studio.hover,
      warning: !this.paused && hardwareStatus(this.hardware, this.ecosystem) !== HardwareState.Ready,
      idle: this.state !== PreviewState.Ready, aiming: this.aiming,
      colorOnly: this.ocrUnsupported && this.state === PreviewState.Ready, textOnly: this.ocrOnly,
      summary: this.ocrTokens.length ? this.pillDisplayLabel(this.ocrTokens[0]) : '',
      resumeLabel: this.resumeLabel, resume: () => this.resume(), choose: () => this.chooseEcosystem(),
      settings: () => this.openSettings(), device: () => this.device(this.ocrUnsupported),
      tools: () => this.setMore(true) })
  }

  @Builder
  liveCard(row: LiveRow, compact: boolean, paged: boolean, measuring: boolean = false) {
    Row({ space: 8 }) {
      if (measuring) {
        Column().width(44).height(44)
      } else {
        FilamentVisual({ mode: 'mini', variantId: row.id, colorsHex: row.match.variant.colorHexes,
          finish: row.match.variant.finish, colorType: row.match.variant.colorType, alphaValue: row.match.variant.alpha,
          visualWidth: compact ? 44 : 48, visualHeight: compact ? 44 : 48 })
      }
      Column({ space: 2 }) {
        Text(localizedName(row.match.variant)).fontColor(D.ink).fontWeight(FontWeight.Medium)
          .fontSize(compact ? D.body : D.cardTitle).width('100%')
          .maxLines(paged ? 3 : 1).textOverflow({ overflow: TextOverflow.Ellipsis })
        Text(row.match.variant.material).fontColor(D.muted).fontSize(D.micro).width('100%')
          .maxLines(paged ? 3 : 1).textOverflow({ overflow: TextOverflow.Ellipsis })
      }.layoutWeight(1).alignItems(HorizontalAlign.Start)
      Text(row.match.scorePercent + '%').fontColor(D.brandText).fontWeight(FontWeight.Medium)
        .fontSize(D.body).fontFeature(D.tabularFeature)
      StudioGlyph({ icon: Glyph.Next, diameter: 16, tint: D.muted })
    }.width('100%').constraintSize({ minHeight: paged ? 64 : compact ? 56 : 72 })
      .padding({ left: 10, right: 8, top: compact ? 6 : 8, bottom: compact ? 6 : 8 })
      .backgroundColor(paged ? D.card : D.cameraSurface).borderRadius(D.groupRadius)
      .border({ width: 0.5, color: D.edge, radius: D.groupRadius })
      .shadow(measuring ? undefined : ShadowStyle.OUTER_DEFAULT_XS)
      .accessibilityGroup(true).focusable(!measuring)
      .onTouch((event: TouchEvent) => this.bindRow(row, event))
      .onFocus(() => { this.live.focused = true; this.pressInvalid = false }).onBlur(() => { this.live.focused = false })
      .onClick(() => this.selectRow(row))
  }

  @Builder
  summary() {
    if (this.live.rows.length) {
      Row({ space: 4 }) {
        SwatchDot({ hex: this.live.rows[0].match.variant.primaryRgbaHex, diameter: 20 })
        Text(this.live.rows[0].match.scorePercent + '%').fontColor(D.ink).fontWeight(FontWeight.Medium).fontSize(D.micro)
      }.height(40).padding({ left: 10, right: 10 }).backgroundColor(D.cameraSurface).borderRadius(D.pill)
        .border({ width: 0.5, color: D.edge, radius: D.pill })
        .accessibilityText(localizedName(this.live.rows[0].match.variant)).focusable(true)
        .onFocus(() => { this.live.focused = true; this.pressInvalid = false }).onBlur(() => { this.live.focused = false })
        .onTouch((event: TouchEvent) => { if (this.live.rows.length) this.bindRow(this.live.rows[0], event) })
        .onClick(() => { if (this.live.rows.length) this.selectRow(this.live.rows[0]) })
    }
  }

  @Builder
  dock(diameter: number, vertical: boolean = false, summary: boolean = false, hideDual: boolean = false) {
    CaptureDock({ vertical: vertical, shutterSize: diameter, busy: this.busy, dual: this.secondRgb.length === 3,
      customLeft: summary || hideDual, toggle: () => this.toggleSecondColor(),
      capture: () => this.sample(true), tools: () => this.setMore(true) }) {
      if (summary) {
        this.summary()
      }
    }
  }

  @Computed
  get pageSize(): number {
    return wholeCandidatePage(this.lowerH - 72, this.rowHeight, this.live.rows.length)
  }

  @Computed
  get pageCount(): number { return this.pageSize ? Math.ceil(this.live.rows.length / this.pageSize) : 1 }

  private turn(delta: number): void {
    this.page = Math.min(this.pageCount - 1, Math.max(0, this.page + delta))
    this.live.scrolling = this.page > 0
    this.live.focused = false
    this.pressInvalid = true
    this.live.cancelPress()
  }

  @Builder
  pager() {
    if (this.pageCount > 1) {
      Row() {
        Button({ type: ButtonType.Circle }) {
          StudioGlyph({ icon: Glyph.Back, diameter: 18, tint: D.ink })
        }.width(48).height(48).backgroundColor(D.card).border({ width: 0.5, color: D.edge, radius: D.pill })
          .enabled(this.page > 0).accessibilityText($r('app.string.snap_prev')).onClick(() => this.turn(-1))
        Text((this.page + 1) + '/' + this.pageCount).fontFeature(D.tabularFeature).fontSize(D.body)
          .fontColor(D.ink).textAlign(TextAlign.Center).layoutWeight(1)
        Button({ type: ButtonType.Circle }) {
          StudioGlyph({ icon: Glyph.Next, diameter: 18, tint: D.ink })
        }.width(48).height(48).backgroundColor(D.card).border({ width: 0.5, color: D.edge, radius: D.pill })
          .enabled(this.page + 1 < this.pageCount).accessibilityText($r('app.string.snap_next')).onClick(() => this.turn(1))
      }.height(48).width('100%')
    }
  }

  // Measure all six text layouts at the final column width, without instantiating hidden canvases.
  // The stack reports its tallest child, including translated names and scaled fonts.
  @Builder
  measureRows() {
    Stack() {
      ForEach(this.live.rows, (row: LiveRow) => {
        this.liveCard(row, true, true, true)
      }, (row: LiveRow) => row.id)
    }.width(this.studio.content.width - 36 - this.studio.hoverControls)
      .visibility(Visibility.Hidden).hitTestBehavior(HitTestMode.None).accessibilityLevel('no-hide-descendants')
      .onAreaChange((_old: Area, area: Area) => {
        this.rowHeight = Math.max(64, Math.ceil(Number(area.height)))
        if (this.page >= this.pageCount) this.turn(-this.page)
      })
  }

  @Builder
  pageRows() {
    Column({ space: 8 }) {
      if (!this.pageSize) {
        if (this.live.rows.length) {
          this.summary()
        } else if (!this.aiming) {
          Text($r('app.string.snap_empty_hint')).fontColor(D.muted).fontSize(D.body)
        }
      } else {
        ForEach(this.live.rows.slice(this.page * this.pageSize, (this.page + 1) * this.pageSize),
          (row: LiveRow) => {
            this.liveCard(row, true, true)
          }, (row: LiveRow) => row.id)
      }
    }.width('100%')
  }

  @Builder
  hoverControls() {
    Column({ space: this.studio.hover?.twoColumns && !this.studio.singleSafePane ? 8 : 0 }) {
      if (this.lowerH >= 112) {
        this.hud()
      }
      if (this.studio.singleSafePane && this.lowerH >= 112) {
        Blank()
        this.dock(52, false, true)
      } else if (this.studio.hover?.twoColumns) {
        Row({ space: 12 }) {
          Column() { this.pageRows() }.layoutWeight(1).height('100%')
          Column({ space: 8 }) {
            this.dock(60, false, false, this.studio.hoverControls < 196)
            this.pager()
          }.width(this.studio.hoverControls).height('100%')
        }.layoutWeight(1).width('100%').alignItems(VerticalAlign.Top)
      } else {
        if (this.lowerH < 64) {
          Scroll() {
            Column() { this.dock(52, false, true) }.width('100%')
          }.height(this.lowerH).scrollBar(BarState.Off)
        } else {
          this.dock(52, false, true)
        }
      }
    }.width(this.studio.content.width).padding(this.studio.hover?.twoColumns && !this.studio.singleSafePane ?
      { left: 12, right: 12, top: 8, bottom: 8 } : { left: 8, right: 8 })
      .height(this.lowerH).position({ x: this.safeX, y: this.lowerY })
      .backgroundColor(this.studio.singleSafePane ? Color.Transparent : D.canvas).clip(true)
  }

  @Builder
  finderControls() {
    if (this.studio.mode === 'SmallSquare') {
      Column() {
        this.hud()
        Blank()
        this.dock(52, false, true)
      }.width(this.finderWidth).height(this.finderHeight)
        .position({ x: this.viewportX, y: this.viewportY }).hitTestBehavior(HitTestMode.Transparent)
        .padding(8)
    } else {
      Column() {
        this.hud()
      }.width(this.studio.content.width).height(this.hudHeight)
        .position({ x: this.safeX, y: this.safeY })
        .padding({ left: this.studio.margin, right: this.studio.margin })
      if (this.live.rows.length && (!this.studio.sideDock || this.finderHeight >= 240)) {
        Row({ space: 10 }) {
          ForEach(this.live.rows.slice(0, this.studio.trayCount), (row: LiveRow) => {
            Column() { this.liveCard(row, this.studio.sideDock, false) }.layoutWeight(1)
          }, (row: LiveRow) => this.studio.mode + String(this.studio.sideDock) + row.id)
        }.width(this.finderWidth).padding({ left: 12, right: 12 })
          .position({ x: this.viewportX, y: this.viewportY + this.finderHeight - (this.studio.sideDock ? 68 : 84) })
          .hitTestBehavior(HitTestMode.Transparent)
      } else if (this.studio.sideDock && this.live.rows.length) {
        Row() { this.summary() }
          .position({ x: this.viewportX + 12, y: this.viewportY + this.finderHeight - 52 })
          .hitTestBehavior(HitTestMode.Transparent)
      }
      if (this.studio.sideDock) {
        Column() {
          this.dock(this.finderHeight < 340 ? 60 : 68, true)
        }.width(84).height(Math.min(284, this.finderHeight))
          .position({ x: this.viewportX + this.finderWidth + 12,
            y: this.viewportY + Math.max(0, (this.finderHeight - Math.min(284, this.finderHeight)) / 2) })
          .borderRadius(42).backgroundColor(D.card)
          .border({ width: 0.5, color: D.edge, radius: 42 }).shadow(ShadowStyle.OUTER_DEFAULT_XS)
      } else {
        Column() {
          this.dock(68)
        }.width(this.studio.content.width).height(84)
          .position({ x: this.safeX, y: this.viewportY + this.finderHeight + 4 })
          .padding({ left: this.studio.margin, right: this.studio.margin })
      }
    }
  }

  @Builder
  tool(icon: Glyph, title: ResourceStr, action: () => void, selected: boolean = false) {
    Button({ type: ButtonType.Normal }) {
      Row({ space: 12 }) {
        StudioGlyph({ icon: icon, tint: selected ? D.brandText : D.muted })
        Text(title).fontColor(selected ? D.brandText : D.ink).fontSize(D.body).layoutWeight(1)
      }.width('100%').padding(8)
    }.width('100%').constraintSize({ minHeight: 48 })
      .backgroundColor(selected ? D.brandTint : D.neutralTint).borderRadius(12)
      .onClick(() => action())
  }

  @Builder
  toolsPanel() {
    Stack({ alignContent: Alignment.BottomEnd }) {
      Column().width('100%').height('100%').backgroundColor('#52000000').onClick(() => this.setMore(false))
      Scroll() {
        Column({ space: 6 }) {
          this.tool(Glyph.Close, $r('app.string.close'), () => this.setMore(false))
          if (this.hasFlash) {
            this.tool(this.torchOn ? Glyph.TorchOn : Glyph.TorchOff,
              this.torchOn ? $r('app.string.snap_flash_disable') : $r('app.string.snap_torch_off'),
              () => this.toggleTorch(), this.torchOn)
          }
          if (this.ocrChecked && !this.ocrUnsupported) {
            this.tool(Glyph.Edit, this.ocrOnly ? $r('app.string.snap_text_disable') : $r('app.string.snap_text'),
              () => this.toggleOcrOnly(), this.ocrOnly)
          }
          if (this.studio.mode === 'SmallSquare' || this.studio.hover) {
            this.tool(Glyph.Dual, this.secondRgb.length ? $r('app.string.snap_dual_remove') : $r('app.string.snap_dual'),
              () => this.toggleSecondColor(), this.secondRgb.length > 0)
          }
          if (this.ocrTokens.length) {
            Text($r('app.string.snap_tokens')).fontSize(D.micro).fontColor(D.muted).width('100%')
            ForEach(this.ocrTokens, (token: StickyToken) => {
              this.tool(Glyph.Close, $r('app.string.snap_remove_token', this.pillDisplayLabel(token)),
                () => this.dismissToken(token.id))
            }, (token: StickyToken) => token.id)
          }
          this.tool(Glyph.Rescan, $r('app.string.snap_reset'), () => { this.resetSignals(); this.setMore(false) })
          this.tool(Glyph.Info, $r('app.string.snap_status'), () => this.device(this.ocrUnsupported))
          if (this.lowerH < 112) {
            this.tool(Glyph.Settings, $r('app.string.settings'), () => { this.setMore(false); this.openSettings() })
            this.tool(Glyph.Nfc, $r('app.string.ecosystem'), () => { this.setMore(false); this.chooseEcosystem() })
          }
        }.width('100%').padding(12)
      }.width(this.studio.hover ? '100%' : Math.min(320, this.studio.content.width - 24))
        .margin(this.studio.hover ? 0 : 12)
        .constraintSize({ maxHeight: this.lowerH - 24 }).backgroundColor(D.card).borderRadius(D.groupRadius)
        .border({ width: 0.5, color: D.edge, radius: D.groupRadius }).shadow(ShadowStyle.OUTER_DEFAULT_SM)
        .scrollBar(BarState.Off)
    }.width(this.studio.content.width).height(this.lowerH).position({ x: this.safeX, y: this.lowerY })
      .clip(true).hitTestBehavior(HitTestMode.Block)
  }

  @Builder
  onboarding() {
    Column() {
      this.hud()
      Scroll() {
        CameraIntro({ message: this.state === PreviewState.Denied ? $r('app.string.camera_denied') :
          this.state === PreviewState.Unavailable ? $r('app.string.camera_unavailable') : $r('app.string.snap_intro_body'),
          starting: this.state === PreviewState.Starting, small: this.lowerH < 400,
          retry: this.state === PreviewState.Denied || this.state === PreviewState.Unavailable,
          enable: () => this.enable(true), manual: () => this.manual() })
      }.layoutWeight(1).width('100%').scrollBar(BarState.Off)
    }.width(this.studio.content.width).height(this.lowerH)
      .padding({ left: this.studio.margin, right: this.studio.margin })
      .position({ x: this.safeX, y: this.lowerY }).backgroundColor(D.canvas).clip(true)
  }

  build() {
    Stack({ alignContent: Alignment.TopStart }) {
      Stack({ alignContent: Alignment.Center }) {
        XComponent({ id: 'filamentPreview', type: XComponentType.SURFACE, controller: this.surface })
          .width(this.childW || '100%').height(this.childH || '100%')
          .onLoad(() => { this.surfaceReady = true; this.tryAutoStart() })
          .onDestroy(() => { this.surfaceReady = false; this.stop() })
        if (this.state === PreviewState.Ready && (!this.studio.singleSafePane || this.lowerH >= 192)) {
          OpticalReticle({ diameter: this.studio.reticle, primary: this.hex(this.rgb), secondary: this.hex(this.secondRgb),
            textOnly: this.ocrOnly, readout: this.studio.readout, above: this.studio.sideDock && this.finderHeight < 400 })
        }
      }.width(this.finderWidth).height(this.finderHeight)
        .position({ x: this.viewportX, y: this.viewportY })
        .borderRadius(this.viewportRadius).clip(true).backgroundColor(D.neutralTint)
        .border({ width: this.viewportRadius ? 0.5 : 0, color: D.edge, radius: this.viewportRadius })
        .hitTestBehavior(this.studio.hover || this.more ? HitTestMode.None : HitTestMode.Default)
        .focusable(!this.studio.hover).accessibilityLevel(this.studio.hover ? 'no-hide-descendants' : 'auto')
        .onClick(() => {
          if (!this.studio.hover && this.state === PreviewState.Ready && !this.more && !this.paused) {
            this.camera.focusCenter()
            this.sample(false)
          }
        })
        .onAreaChange((_old: Area, area: Area) => {
          const w = Number(area.width)
          const h = Number(area.height)
          if (w > 0 && h > 0 && (w !== this.surfaceWidthVp || h !== this.surfaceHeightVp)) {
            // A fold can change the source's crop without changing either camera ID or rotation.
            this.probes = 0
            this.surfaceWidthVp = w
            this.surfaceHeightVp = h
            this.clock.invalidate()
            this.busy = false
            this.syncSurfaceAspectRect()
          }
        })
      if (this.state === PreviewState.Ready && this.studio.hover?.twoColumns && !this.studio.singleSafePane) {
        this.measureRows()
      }
      if (this.state !== PreviewState.Ready) {
        this.onboarding()
      } else if (this.more) {
        this.toolsPanel()
      } else if (this.resumeLabel !== '') {
        Column() { this.hud() }.width(this.studio.content.width).height(this.hudHeight)
          .padding({ left: this.studio.margin, right: this.studio.margin })
          .position({ x: this.safeX, y: this.lowerY })
      } else if (this.studio.hover) {
        this.hoverControls()
      } else {
        this.finderControls()
      }
    }.width('100%').height('100%').backgroundColor(D.canvas)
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
