// SPDX-License-Identifier: GPL-3.0-or-later
import { LengthMetrics } from '@kit.ArkUI'
import { HarmonyDesignTokens as D } from '../theme/HarmonyDesignTokens'
import { FilamentVisual, SwatchDot } from './SwatchView'
import { Glyph, StudioGlyph } from './StudioGlyph'
import { HeaderTail } from './StudioHeader'
import { PrinterEcosystem as Eco, StudioAppearance, UiServices } from './UiModels'

@ComponentV2
export struct OpticalReticle {
  @Param diameter: number = 100
  @Param primary: string = ''
  @Param secondary: string = ''
  @Param textOnly: boolean = false
  @Param readout: boolean = true
  @Param above: boolean = false
  private ctx: CanvasRenderingContext2D = new CanvasRenderingContext2D(new RenderingContextSettings(true))
  private ready: boolean = false

  @Monitor('diameter', 'primary', 'textOnly')
  draw(): void {
    if (!this.ready) return
    const c = this.ctx
    const mid = this.diameter / 2 + 8
    const radius = mid - 9
    c.clearRect(0, 0, c.width, c.height)
    c.save()
    c.translate(mid, mid)
    for (let pass = 0; pass < 2; pass++) {
      c.lineWidth = pass ? 1.5 : 3.5
      c.strokeStyle = pass ? '#FFFFFF' : 'rgba(0,0,0,0.68)'
      c.beginPath()
      if (this.textOnly) {
        for (const x of [-1, 1]) {
          for (const y of [-1, 1]) {
            c.moveTo(x * (radius - 14), y * radius * 0.68)
            c.lineTo(x * radius, y * radius * 0.68)
            c.lineTo(x * radius, y * (radius * 0.68 - 14))
          }
        }
      } else {
        c.arc(0, 0, radius, 0, Math.PI * 2)
        for (let i = 0; i < 4; i++) {
          const angle = i * Math.PI / 2
          c.moveTo(Math.cos(angle) * (radius + 2), Math.sin(angle) * (radius + 2))
          c.lineTo(Math.cos(angle) * (radius + 7), Math.sin(angle) * (radius + 7))
        }
        c.moveTo(2, 0)
        c.arc(0, 0, 2, 0, Math.PI * 2)
      }
      c.stroke()
    }
    if (this.primary && !this.textOnly) {
      c.beginPath()
      c.arc(0, 0, radius - 5, -125 * Math.PI / 180, -55 * Math.PI / 180)
      c.lineWidth = 4
      c.strokeStyle = this.primary
      c.stroke()
    }
    c.restore()
  }

  build() {
    Stack() {
      Canvas(this.ctx).width(this.diameter + 16).height(this.diameter + 16)
        .onReady(() => { this.ready = true; this.draw() })
      if (this.textOnly) {
        Text($r('app.string.snap_text')).fontSize(D.micro).fontColor(D.ink).backgroundColor(D.hudGlass)
          .border({ width: 0.5, color: D.edge, radius: 8 }).padding({ left: 8, right: 8, top: 4, bottom: 4 }).borderRadius(8)
      } else if (this.readout && this.primary) {
        Flex({
          justifyContent: FlexAlign.Center,
          wrap: FlexWrap.Wrap,
          space: { main: LengthMetrics.vp(10), cross: LengthMetrics.vp(4) }
        }) {
          ReticleChip({ hex: this.primary, label: $r('app.string.snap_sample_first'), showLabel: this.secondary.length > 0 })
          if (this.secondary) {
            ReticleChip({ hex: this.secondary, label: $r('app.string.snap_sample_second'), showLabel: true })
          }
        }.width(this.secondary ? (UiServices.appearance.fontScale > 1.15 ? 184 : 278) : 112)
          .padding(6).backgroundColor(D.hudGlass).borderRadius(16)
          .border({ width: 0.5, color: D.edge, radius: 16 })
          .offset({ y: (this.above ? -1 : 1) * (this.diameter / 2 + (this.secondary && UiServices.appearance.fontScale > 1.15 ? 42 : 28)) })
      }
    }.hitTestBehavior(HitTestMode.None)
  }
}

@ComponentV2
struct ReticleChip {
  @Require @Param hex: string
  @Require @Param label: Resource
  @Param showLabel: boolean = false

  build() {
    Row({ space: 5 }) {
      SwatchDot({ hex: this.hex, diameter: 16 })
      if (this.showLabel) {
        Text(this.label).fontSize(D.micro).fontColor(D.muted)
      }
      Text(this.hex).fontSize(D.micro).fontFeature(D.tabularFeature).fontColor(D.ink)
    }
  }
}

@ComponentV2
export struct SnapHud {
  @Param ecosystem: Eco = Eco.AMS_COMPATIBLE
  @Param small: boolean = false
  @Param warning: boolean = false
  @Param solid: boolean = false
  @Param aiming: boolean = false
  @Param colorOnly: boolean = false
  @Param textOnly: boolean = false
  @Param summary: string = ''
  @Param resumeLabel: ResourceStr = ''
  @Param idle: boolean = false
  @Event choose: () => void = () => {}
  @Event settings: () => void = () => {}
  @Event resume: () => void = () => {}
  @Event device: () => void = () => {}
  @Event tools: () => void = () => {}

  @Local private showHint: boolean = false

  aboutToAppear(): void { this.showHint = this.aiming }

  @Monitor('aiming')
  onHintChange(): void {
    this.getUIContext().animateTo({ duration: 160 }, () => { this.showHint = this.aiming })
  }

  private label(): ResourceStr {
    if (this.warning && this.textOnly) return $r('app.string.snap_text_status')
    if (this.warning) return this.colorOnly ? $r('app.string.snap_combined') : 'NFC !'
    if (this.textOnly) return $r('app.string.snap_text')
    if (this.colorOnly) return $r('app.string.snap_color_only_short')
    return this.summary || $r('app.string.snap_sampling')
  }

  build() {
    Row({ space: 6 }) {
      if (this.resumeLabel === '' && (!this.idle || this.warning)) {
        Row({ space: 4 }) {
          if (this.warning && !this.showHint) {
            StudioGlyph({ icon: Glyph.Warning, diameter: 16, tint: D.warningText })
          }
          if (this.showHint && !this.textOnly) {
            Text($r('app.string.snap_hint')).fontSize(D.micro).fontColor(D.ink)
              .transition(TransitionEffect.OPACITY)
          } else {
            Text(this.small && this.warning ? 'NFC' : this.label())
              .fontSize(D.micro).fontWeight(FontWeight.Medium)
              .fontColor(this.warning ? D.warningText : D.ink)
              .maxLines(1).textOverflow({ overflow: TextOverflow.Ellipsis })
              .transition(TransitionEffect.OPACITY)
          }
        }
          .height(34).padding({ left: 12, right: 12 }).borderRadius(D.pill)
          .constraintSize({ maxWidth: this.small ? '52%' : '56%' })
          .backgroundColor(this.warning ? D.warningTint : (this.small ? D.hudGlass : D.card))
          .border({ width: 0.5, color: D.edge, radius: D.pill })
          .responseRegion({ x: 0, y: this.small ? -3 : -7, width: '100%', height: this.small ? 40 : 48 })
          .accessibilityGroup(true)
          .accessibilityText(this.warning || this.colorOnly ? $r('app.string.snap_status') : $r('app.string.snap_tools')).onClick(() => {
            if (this.warning || this.colorOnly) this.device()
            else this.tools()
          })
      }
      Blank()
      HeaderTail({ camera: false, small: this.small, ecosystem: this.ecosystem, resumeLabel: this.resumeLabel,
        resume: () => this.resume(), choose: () => this.choose(), settings: () => this.settings() })
    }.height(this.small ? 40 : 48).width('100%')
  }
}

@ComponentV2
export struct CameraIntro {
  @Require @Param message: Resource
  @Param starting: boolean = false
  @Param retry: boolean = false
  @Param small: boolean = false
  @Event enable: () => void = () => {}
  @Event manual: () => void = () => {}
  @Local private appearance: StudioAppearance = UiServices.appearance
  private thread: CanvasRenderingContext2D = new CanvasRenderingContext2D(new RenderingContextSettings(true))
  private threadReady: boolean = false

  @Monitor('appearance.dark')
  drawThread(): void {
    if (!this.threadReady) return
    const c = this.thread
    c.clearRect(0, 0, c.width, c.height)
    c.lineWidth = 2.5
    c.strokeStyle = this.appearance.dark ? '#63E4BA' : '#006A50'
    c.beginPath()
    c.moveTo(96, 96)
    c.bezierCurveTo(136, 143, 180, 133, 220, 70)
    c.stroke()
    c.lineWidth = 1.5
    c.strokeStyle = this.appearance.dark ? '#F1F6F4' : '#142421'
    c.beginPath()
    c.arc(220, 70, 23, 0, Math.PI * 2)
    c.stroke()
  }

  build() {
    Column({ space: this.small ? 4 : 12 }) {
      Stack() {
        FilamentVisual({ variantId: 'jade', mode: 'hero', colorsHex: ['00B883FF'], finish: 'silk',
          visualWidth: this.small ? 64 : 156, visualHeight: this.small ? 52 : 124 })
        if (!this.small) {
          Canvas(this.thread).width(260).height(132).onReady(() => {
            this.threadReady = true
            this.drawThread()
          })
        }
      }
      Text($r('app.string.snap_intro_title')).fontWeight(FontWeight.Bold).fontColor(D.ink)
        .fontSize(this.small ? D.cardTitle : D.pageTitle).textAlign(TextAlign.Center)
      if (!this.small || this.retry) {
        Text(this.message).fontSize(D.body).fontColor(D.muted).textAlign(TextAlign.Center)
      }
      if (this.starting) {
        LoadingProgress().width(48).height(48).color(D.brand)
      } else {
        Button(this.retry ? $r('app.string.snap_aim_retry') : $r('app.string.enable_camera'))
          .height(48).width('85%').fontSize(D.cardTitle).fontColor(D.brandOn).backgroundColor(D.brand)
          .onClick(() => this.enable())
      }
      Button($r('app.string.snap_browse_catalog')).height(this.small ? 40 : 48)
        .fontColor(D.brandText).backgroundColor(D.brandTint).width('85%').onClick(() => this.manual())
    }.width('100%').constraintSize({ maxWidth: 420 }).padding({ left: 16, right: 16, top: this.small ? 4 : 24 })
  }
}

@Builder
function emptySlot() {}

@ComponentV2
struct DockSideButton {
  @Require @Param icon: Glyph
  @Require @Param label: Resource
  @Param active: boolean = false
  @Param vertical: boolean = false
  @Event action: () => void = () => {}

  build() {
    Button({ type: ButtonType.Circle }) {
      StudioGlyph({ icon: this.icon, diameter: 22, selected: this.active, tint: this.active ? D.brandOn : D.ink })
    }.width(48).height(48).backgroundColor(this.active ? D.brand : (this.vertical ? D.neutralTint : D.card))
      .border({ width: this.active ? 0 : 0.5, color: D.edge, radius: D.pill })
      .shadow(this.vertical ? undefined : ShadowStyle.OUTER_DEFAULT_XS)
      .accessibilityText(this.label).onClick(() => this.action())
  }
}

@ComponentV2
export struct CaptureDock {
  @Param shutterSize: number = 68
  @Param vertical: boolean = false
  @Param busy: boolean = false
  @Param dual: boolean = false
  @Param customLeft: boolean = false
  @BuilderParam left: () => void = emptySlot
  @Event toggle: () => void = () => {}
  @Event tools: () => void = () => {}
  @Event capture: () => void = () => {}

  build() {
    Flex({ direction: this.vertical ? FlexDirection.Column : FlexDirection.Row,
      alignItems: ItemAlign.Center, justifyContent: FlexAlign.Center }) {
      Stack() {
        if (this.customLeft) {
          this.left()
        } else {
          DockSideButton({
            icon: Glyph.Dual,
            label: this.dual ? $r('app.string.snap_dual_remove') : $r('app.string.snap_dual'),
            active: this.dual,
            vertical: this.vertical,
            action: () => this.toggle()
          })
        }
      }.layoutWeight(1)
      Button({ type: ButtonType.Circle }) {
        Stack() {
          if (this.busy) {
            LoadingProgress().width(26).height(26).color(D.brand)
          } else {
            Column().width(this.shutterSize - 12).height(this.shutterSize - 12).borderRadius(D.pill)
              .backgroundColor(D.brand)
          }
        }
      }.width(this.shutterSize).height(this.shutterSize).border({ width: 2.5, color: D.brand, radius: D.pill })
        .backgroundColor(D.card).shadow(ShadowStyle.OUTER_DEFAULT_XS).enabled(!this.busy)
        .scale({ x: this.busy ? 0.94 : 1, y: this.busy ? 0.94 : 1 }).animation({ duration: 120 })
        .accessibilityText($r('app.string.snap_capture_a11y')).onClick(() => this.capture())
      Stack() {
        DockSideButton({
          icon: Glyph.Tools,
          label: $r('app.string.snap_tools'),
          active: false,
          vertical: this.vertical,
          action: () => this.tools()
        })
      }.layoutWeight(1)
    }.width('100%').height(this.vertical ? '100%' : this.shutterSize + (this.shutterSize === 68 ? 16 : 12))
  }
}
