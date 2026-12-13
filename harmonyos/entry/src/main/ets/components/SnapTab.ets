// SPDX-License-Identifier: GPL-3.0-or-later
import { abilityAccessCtrl, common } from '@kit.AbilityKit'
import { CameraPreview, centerRgb, CoreVisionOcrService, OcrStatus } from '../vision/CoreVisionOcrService'
import { HarmonyDesignTokens as D } from '../theme/HarmonyDesignTokens'
import { BreakpointKeys, useSplitSnapLayout } from '../theme/BreakpointSystem'
import { FilamentVariant, HardwareState, LabColor, MatchCandidate, PrinterEcosystem as Eco, TagChipFamily, UiServices } from './UiModels'
import { rgbToLab } from '../domain/ColorMath'
import { extractFrameTokens } from '../domain/OcrNormalizer'
import { protocol } from './Ecosystems'
import { FilamentSwatch } from './SwatchView'
import { bilingualTitle, CircularIconBtn } from './Shared'

enum PreviewState { Idle, Starting, Ready, Denied, Unavailable }

export interface SnapFrozenPayload {
  candidates: MatchCandidate[]
  status: OcrStatus
  primaryHex: string
  secondaryHex: string
  primaryLab?: LabColor
  secondaryLab?: LabColor
  ocrText: string
  ocrOnly: boolean
  pills: string[]
}

@Component
export struct SnapTab {
  @Prop @Watch('visibilityChanged') active: boolean = false
  @Prop ecosystem: Eco = Eco.AMS_COMPATIBLE
  @Prop hardware: HardwareState = HardwareState.Unknown
  matches: (payload: SnapFrozenPayload) => void = () => {}
  quickWrite: (variant: FilamentVariant) => void = () => {}
  manual: () => void = () => {}
  chooseEcosystem: () => void = () => {}
  openSettings: () => void = () => {}

  @StorageProp(BreakpointKeys.WIDTH_BP) bp: string = 'sm'
  @StorageProp(BreakpointKeys.WIN_WIDTH_VP) winWidthVp: number = 390
  @StorageProp(BreakpointKeys.WIN_HEIGHT_VP) winHeightVp: number = 844
  @StorageProp(BreakpointKeys.SAFE_TOP_VP) safeTopVp: number = 36

  @State private state: PreviewState = PreviewState.Idle
  @State private rgb: number[] = []
  @State private secondRgb: number[] = []
  @State private torchOn: boolean = false
  @State private hasFlash: boolean = false
  @State private ocrOnly: boolean = false
  @State private ocrText: string = ''
  @State private ocrPills: string[] = []
  @State private dismissedPills: string[] = []
  @State private liveTop: MatchCandidate[] = []
  @State private busy: boolean = false

  private surface: XComponentController = new XComponentController()
  private camera: CameraPreview = new CameraPreview()
  private ocr: CoreVisionOcrService = new CoreVisionOcrService()
  private timer: number = -1
  private generation: number = 0
  private sampling: boolean = false
  private ocrTick: number = 0
  private pending: Promise<void> = Promise.resolve()

  private visibilityChanged(): void {
    if (!this.active) {
      this.stop()
    }
  }

  aboutToDisappear(): void {
    this.stop()
  }

  private stop(): void {
    this.generation++
    clearInterval(this.timer)
    this.state = PreviewState.Idle
    this.torchOn = false
    this.busy = false
    this.pending = this.pending.then(async () => {
      await this.camera.release()
      await this.ocr.release()
    })
  }

  private async enable(): Promise<void> {
    const token = ++this.generation
    this.state = PreviewState.Starting
    const context = getContext(this) as common.UIAbilityContext
    try {
      const permission = await abilityAccessCtrl.createAtManager()
        .requestPermissionsFromUser(context, ['ohos.permission.CAMERA'])
      if (token !== this.generation || !this.active) {
        return
      }
      if (permission.authResults[0] !== 0) {
        this.state = PreviewState.Denied
        return
      }
      const id = this.surface.getXComponentSurfaceId()
      this.pending = this.pending.then(async () => {
        if (token !== this.generation) {
          return
        }
        const ok = await this.camera.start(context, id)
        if (token === this.generation) {
          this.state = ok ? PreviewState.Ready : PreviewState.Unavailable
          this.hasFlash = ok ? this.camera.hasFlash() : false
          if (ok) {
            this.timer = setInterval(() => this.sample(false), 550)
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

  private activeOcrText(): string {
    if (!this.ocrText) return ''
    if (this.dismissedPills.length === 0) return this.ocrText
    const kept = this.ocrPills.filter((p: string) => !this.dismissedPills.includes(p))
    return kept.join(' ')
  }

  private visiblePills(): string[] {
    return this.ocrPills.filter((p: string) => !this.dismissedPills.includes(p))
  }

  private extractPills(rawText: string): string[] {
    if (!rawText.trim()) return []
    const sig = extractFrameTokens(rawText, UiServices.actions?.catalog() ?? [])
    const pills: string[] = []
    sig.exactCodes.forEach((c: string) => pills.push(c))
    sig.basePolymers.forEach((p: string) => {
      if (!pills.includes(p)) pills.push(p)
    })
    sig.finishes.forEach((f: string) => {
      const label = f.toUpperCase()
      if (!pills.includes(label)) pills.push(label)
    })
    sig.colorKeywords.forEach((k: string) => {
      if (pills.length < 6 && !pills.includes(k)) pills.push(k)
    })
    return pills.slice(0, 6)
  }

  private runMatcher(topK: number): MatchCandidate[] {
    const primaryLab = this.rgb.length === 3 ? rgbToLab(this.rgb[0], this.rgb[1], this.rgb[2]) : null
    const secondaryLab = this.secondRgb.length === 3 ? rgbToLab(this.secondRgb[0], this.secondRgb[1], this.secondRgb[2]) : null
    const text = this.activeOcrText()
    if (UiServices.matchQuery) {
      return UiServices.matchQuery({
        primaryLab: primaryLab,
        secondaryLab: secondaryLab,
        ocrText: text,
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
    if (this.state !== PreviewState.Ready || this.busy || (!capture && this.sampling)) {
      return
    }
    const token = this.generation
    this.sampling = true
    this.busy = capture
    this.ocrTick++
    const shouldOcr = capture || this.ocrTick % 3 === 0

    this.pending = this.pending.then(async () => {
      if (this.generation !== token) {
        return
      }
      const frame = await this.camera.frame()
      try {
        const rgb = await centerRgb(frame)
        if (token === this.generation) {
          this.rgb = [rgb.r, rgb.g, rgb.b]
          let status = OcrStatus.Empty
          if (shouldOcr) {
            const label = await this.ocr.recognizeFromPixelMap(frame)
            status = label.status
            if (token === this.generation && label.text.length > 0) {
              this.ocrText = label.text
              this.ocrPills = this.extractPills(label.text)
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
              this.matches({
                candidates: ranked,
                status: status,
                primaryHex: this.hex(this.rgb),
                secondaryHex: this.secondRgb.length === 3 ? this.hex(this.secondRgb) : '',
                primaryLab: pLab,
                secondaryLab: sLab,
                ocrText: this.activeOcrText(),
                ocrOnly: this.ocrOnly,
                pills: this.visiblePills()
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
    this.ocrOnly = !this.ocrOnly
    this.liveTop = this.runMatcher(3)
  }

  private resetSignals(): void {
    this.secondRgb = []
    this.ocrText = ''
    this.ocrPills = []
    this.dismissedPills = []
    this.ocrOnly = false
    this.liveTop = this.runMatcher(3)
  }

  private dismissPill(pill: string): void {
    if (!this.dismissedPills.includes(pill)) {
      this.dismissedPills = this.dismissedPills.concat([pill])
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
  topHudBar() {
    Column({ space: 8 }) {
      Row({ space: 8 }) {
        if (this.visiblePills().length > 0) {
          Scroll() {
            Row({ space: 6 }) {
              ForEach(this.visiblePills(), (pill: string) => {
                Row({ space: 4 }) {
                  Text(pill)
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
                .onClick(() => this.dismissPill(pill))
              }, (pill: string) => pill)
            }
          }
          .scrollable(ScrollDirection.Horizontal)
          .scrollBar(BarState.Off)
          .layoutWeight(1)
        } else {
          Row() {
            Text($r('app.string.snap_hint'))
              .fontSize(12)
              .fontColor('#EBF5F7FA')
              .maxLines(1)
              .textOverflow({ overflow: TextOverflow.Ellipsis })
          }
          .layoutWeight(1)
          .height(38)
          .padding({ left: 14, right: 14 })
          .backgroundColor(D.cameraGlass)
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
        .padding({ left: 12, right: 10 })
        .backgroundColor(D.cameraGlass)
        .borderRadius(D.pill)
        .border({ width: 0.5, color: D.cameraGlassBorder })
        .responseRegion({ x: 0, y: -5, width: '100%', height: 48 })
        .onClick(this.chooseEcosystem)

        CircularIconBtn({
          icon: $r('app.media.settings'),
          iconColor: '#FFFFFF',
          bgColor: D.cameraGlass,
          ringColor: D.cameraGlassBorder,
          label: $r('app.string.settings'),
          btnSize: 38,
          iconSize: 20,
          action: this.openSettings
        })
      }.width('100%').alignItems(VerticalAlign.Center)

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
        .borderRadius(12)
        .border({ width: 0.5, color: '#66FF9642' })
        .onClick(() => {
          if (this.hardware === HardwareState.NoClassic) {
            this.chooseEcosystem()
          }
        })
      }
    }
    .width('100%')
    .padding({ left: 16, right: 16, top: Math.max(12, this.safeTopVp + 6) })
  }

  @Builder
  reticleOverlay() {
    Column({ space: 12 }) {
      Stack() {
        Circle()
          .width(96)
          .height(96)
          .fill(Color.Transparent)
          .stroke('#D9FFFFFF')
          .strokeWidth(2.5)
        Circle()
          .width(84)
          .height(84)
          .fill(Color.Transparent)
          .stroke(this.rgb.length === 3 ? this.hex(this.rgb) : D.cameraBrand)
          .strokeWidth(4)
        // Crosshair tick center dot
        Circle()
          .width(8)
          .height(8)
          .fill(this.rgb.length === 3 ? this.hex(this.rgb) : '#FFFFFF')
          .stroke('#88000000')
          .strokeWidth(1)
      }
      .onClick(() => {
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
        .borderRadius(D.pill)
        .border({ width: 0.5, color: D.cameraGlassBorder })
      } else if (this.rgb.length === 3) {
        Row({ space: 8 }) {
          Circle()
            .width(12)
            .height(12)
            .fill(this.hex(this.rgb))
            .stroke('#CCFFFFFF')
            .strokeWidth(1)
          Text($r('app.string.snap_color_locked', this.hex(this.rgb)))
            .fontSize(12)
            .fontWeight(600)
            .fontColor('#FFFFFF')
            .fontFamily('monospace')
            .fontFeature(D.tabularFeature)
        }
        .padding({ left: 12, right: 12, top: 6, bottom: 6 })
        .backgroundColor(D.cameraGlassStrong)
        .borderRadius(D.pill)
        .border({ width: 0.5, color: D.cameraGlassBorder })
      }
    }
    .alignItems(HorizontalAlign.Center)
  }

  @Builder
  toolPill(icon: Resource, label: Resource, active: boolean, dotHex: string, onTap: () => void) {
    Row({ space: 6 }) {
      if (dotHex) {
        Circle().width(12).height(12).fill(dotHex).stroke('#80000000').strokeWidth(1)
      } else {
        Image(icon)
          .width(15)
          .height(15)
          .fillColor(active ? D.cameraBrandOn : '#FFFFFF')
      }
      Text(label)
        .fontSize(12)
        .fontWeight(FontWeight.Medium)
        .fontColor(active ? D.cameraBrandOn : '#FFFFFF')
        .maxLines(1)
    }
    .height(36)
    .padding({ left: 12, right: 12 })
    .backgroundColor(active ? D.cameraBrand : D.cameraGlass)
    .borderRadius(D.pill)
    .border({ width: 0.5, color: active ? D.cameraBrand : D.cameraGlassBorder })
    .responseRegion({ x: 0, y: -6, width: '100%', height: 48 })
    .onClick(onTap)
  }

  @Builder
  liveTopCard() {
    if (this.liveTop.length > 0) {
      Row({ space: 10 }) {
        FilamentSwatch({
          colorsHex: this.liveTop[0].variant.colorHexes,
          colorType: this.liveTop[0].variant.colorType,
          finish: this.liveTop[0].variant.finish,
          alphaValue: this.liveTop[0].variant.alpha,
          boxSize: 40,
          cornerRadius: 8,
          showFinishTag: false
        })

        Column({ space: 2 }) {
          Row({ space: 6 }) {
            Text(bilingualTitle(this.liveTop[0].variant))
              .fontSize(14)
              .fontWeight(600)
              .fontColor('#FFFFFF')
              .maxLines(1)
              .textOverflow({ overflow: TextOverflow.Ellipsis })
              .layoutWeight(1)
            Text(this.liveTop[0].scorePercent + '%')
              .fontSize(13)
              .fontWeight(FontWeight.Bold)
              .fontColor(D.cameraBrand)
              .fontFeature(D.tabularFeature)
          }.width('100%')

          Text(this.liveTop[0].reasonBadge +
            (this.liveTop[0].deltaE !== null ? ' · ΔE ' + this.liveTop[0].deltaE!.toFixed(1) : ''))
            .fontSize(12)
            .fontColor('#B8FFFFFF')
            .fontFeature(D.tabularFeature)
            .maxLines(1)
            .textOverflow({ overflow: TextOverflow.Ellipsis })
        }.layoutWeight(1).alignItems(HorizontalAlign.Start)

        Button(this.ecosystem === Eco.SNAPMAKER_U1 || (this.ecosystem === Eco.AMS_COMPATIBLE && !this.liveTop[0].variant.isWritable)
          ? $r('app.string.action_view') : $r('app.string.action_write'))
          .height(36)
          .constraintSize({ minWidth: 58 })
          .padding({ left: 14, right: 14 })
          .fontSize(13)
          .fontWeight(FontWeight.Bold)
          .fontColor(D.cameraBrandOn)
          .backgroundColor(D.cameraBrand)
          .borderRadius(D.pill)
          .responseRegion({ x: 0, y: -6, width: '100%', height: 48 })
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
      .padding({ left: 12, right: 10, top: 10, bottom: 10 })
      .backgroundColor(D.cameraCardBg)
      .borderRadius(D.cardRadius)
      .border({ width: 0.5, color: D.cameraGlassBorder })
      .onClick(() => this.sample(true))
    }
  }

  @Builder
  sideAction(icon: Resource, label: Resource, onTap: () => void) {
    Column({ space: 4 }) {
      Stack() {
        Circle()
          .width(42)
          .height(42)
          .fill(D.cameraGlass)
          .stroke(D.cameraGlassBorder)
          .strokeWidth(0.5)
        Image(icon).width(20).height(20).fillColor('#FFFFFF')
      }
      Text(label)
        .fontSize(11)
        .fontColor('#E0FFFFFF')
        .maxLines(1)
    }
    .width(64)
    .height(64)
    .justifyContent(FlexAlign.Center)
    .onClick(onTap)
  }

  @Builder
  controlsDock() {
    Column({ space: 12 }) {
      // Tool pills row
      Scroll() {
        Row({ space: 8 }) {
          if (this.hasFlash) {
            this.toolPill(
              this.torchOn ? $r('app.media.torch_on') : $r('app.media.torch_off'),
              this.torchOn ? $r('app.string.snap_torch_on') : $r('app.string.snap_torch_off'),
              this.torchOn,
              '',
              () => this.toggleTorch()
            )
          }
          this.toolPill(
            $r('app.media.dual_color'),
            this.secondRgb.length === 3 ? $r('app.string.snap_second_color_set') : $r('app.string.snap_second_color_add'),
            this.secondRgb.length === 3,
            this.secondRgb.length === 3 ? this.hex(this.secondRgb) : '',
            () => this.toggleSecondColor()
          )
          this.toolPill(
            $r('app.media.text_only'),
            this.ocrOnly ? $r('app.string.snap_text_only_on') : $r('app.string.snap_text_only_off'),
            this.ocrOnly,
            '',
            () => this.toggleOcrOnly()
          )
        }
      }
      .scrollable(ScrollDirection.Horizontal)
      .scrollBar(BarState.Off)
      .width('100%')

      // Live top-1 preview card
      this.liveTopCard()

      // 3-slot balanced shutter deck: Reset | Big Green Shutter | Catalog
      Row() {
        if (this.visiblePills().length > 0 || this.secondRgb.length === 3 || this.ocrOnly) {
          this.sideAction($r('app.media.refresh'), $r('app.string.snap_reset'), () => this.resetSignals())
        } else {
          Blank().width(64)
        }

        Blank()

        Stack() {
          Circle()
            .width(72)
            .height(72)
            .fill(Color.Transparent)
            .stroke(this.busy ? '#73FFFFFF' : '#FFFFFF')
            .strokeWidth(3)
          Circle()
            .width(58)
            .height(58)
            .fill(this.busy ? D.cameraGlass : D.cameraBrand)
          if (this.busy) {
            LoadingProgress().width(24).height(24).color('#FFFFFF')
          } else {
            Text($r('app.string.snap_shutter_short'))
              .fontSize(15)
              .fontWeight(FontWeight.Bold)
              .fontColor(D.cameraBrandOn)
          }
        }
        .width(72)
        .height(72)
        .accessibilityText($r('app.string.shutter'))
        .onClick(() => {
          if (!this.busy) {
            this.sample(true)
          }
        })

        Blank()

        this.sideAction($r('app.media.catalog'), $r('app.string.snap_browse_catalog'), this.manual)
      }
      .width('100%')
      .padding({ left: 8, right: 8 })
      .alignItems(VerticalAlign.Center)
    }
    .width('100%')
  }

  @Builder
  cameraPlaceholder() {
    Column({ space: 16 }) {
      Stack() {
        Circle().width(76).height(76).fill('#1F2BD468')
        Image($r('app.media.snap')).width(36).height(36).fillColor(D.cameraBrand)
      }

      if (this.state === PreviewState.Starting) {
        LoadingProgress().color(D.cameraBrand).width(40).height(40)
      } else {
        Text($r('app.string.snap_title'))
          .fontSize(22)
          .fontWeight(FontWeight.Bold)
          .fontColor('#FFFFFF')
        Text(this.message())
          .fontSize(14)
          .fontColor('#B8FFFFFF')
          .textAlign(TextAlign.Center)
          .lineHeight(21)
          .constraintSize({ maxWidth: 320 })

        Column({ space: 10 }) {
          Button($r('app.string.enable_camera'))
            .width('100%')
            .height(D.touch)
            .fontSize(15)
            .fontWeight(600)
            .fontColor(D.cameraBrandOn)
            .backgroundColor(D.cameraBrand)
            .borderRadius(D.pill)
            .onClick(() => this.enable())

          Button($r('app.string.manual_search'))
            .width('100%')
            .height(D.touch)
            .fontSize(15)
            .fontWeight(FontWeight.Medium)
            .fontColor('#FFFFFF')
            .backgroundColor(D.cameraGlass)
            .borderRadius(D.pill)
            .border({ width: 0.5, color: D.cameraGlassBorder })
            .onClick(this.manual)
        }
        .width('100%')
        .constraintSize({ maxWidth: 300 })
        .margin({ top: 4 })
      }
    }
    .width('100%')
    .height('100%')
    .padding(24)
    .justifyContent(FlexAlign.Center)
    .alignItems(HorizontalAlign.Center)
    .backgroundColor('#0D1114')
  }

  @Builder
  cameraSurface() {
    Stack() {
      XComponent({ id: 'filamentPreview', type: XComponentType.SURFACE, controller: this.surface })
        .width('100%')
        .height('100%')
      if (this.state === PreviewState.Ready) {
        this.reticleOverlay()
      } else {
        this.cameraPlaceholder()
      }
    }
    .width('100%')
    .height('100%')
    .backgroundColor('#000000')
  }

  build() {
    if (useSplitSnapLayout(this.bp, this.winWidthVp, this.winHeightVp)) {
      // Shift Layout (挪移布局) for md/lg foldables, Pura X wide-fold, Mate XT, tablets & landscape
      Row() {
        Stack({ alignContent: Alignment.Top }) {
          this.cameraSurface()
        }
        .layoutWeight(58)
        .height('100%')
        .clip(true)

        Column() {
          this.topHudBar()
          Blank()
          if (this.state === PreviewState.Ready) {
            Column() {
              this.controlsDock()
            }.padding({ left: 16, right: 16, bottom: 20 })
          } else {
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
            .margin({ left: 16, right: 16, bottom: 24 })
            .backgroundColor(D.cameraGlass)
            .borderRadius(D.cardRadius)
            .border({ width: 0.5, color: D.cameraGlassBorder })
          }
        }
        .layoutWeight(42)
        .constraintSize({ maxWidth: 420 })
        .height('100%')
        .backgroundColor('#0E1012')
        .border({ width: { left: 0.5 }, color: '#26FFFFFF' })
      }
      .width('100%')
      .height('100%')
      .backgroundColor('#000000')
    } else {
      // Full-bleed vertical immersive viewfinder for xs / sm straight & wide-straight phones
      Stack() {
        this.cameraSurface()

        // Top & bottom subtle dark scrim gradients
        if (this.state === PreviewState.Ready) {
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

        Column() {
          this.topHudBar()
          Blank()
          if (this.state === PreviewState.Ready) {
            Column() {
              this.controlsDock()
            }
            .width('100%')
            .padding({ left: 16, right: 16, bottom: 16 })
          }
        }
        .width('100%')
        .height('100%')
        .hitTestBehavior(HitTestMode.Transparent)
      }
      .width('100%')
      .height('100%')
      .backgroundColor('#000000')
    }
  }
}
