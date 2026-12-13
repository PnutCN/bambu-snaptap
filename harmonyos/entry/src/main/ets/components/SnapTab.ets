// SPDX-License-Identifier: GPL-3.0-or-later
import { abilityAccessCtrl, common } from '@kit.AbilityKit'
import { CameraPreview, centerRgb, CoreVisionOcrService, OcrStatus } from '../vision/CoreVisionOcrService'
import { HarmonyDesignTokens as D } from '../theme/HarmonyDesignTokens'
import { MatchCandidate, UiServices } from './UiModels'
import { rgbToLab } from '../domain/ColorMath'

enum PreviewState { Idle, Starting, Ready, Denied, Unavailable }

@Component
export struct SnapTab {
  @Prop @Watch('visibilityChanged') active: boolean = false
  matches: (items: MatchCandidate[], status: OcrStatus) => void = () => {}
  manual: () => void = () => {}
  @State private state: PreviewState = PreviewState.Idle
  @State private rgb: number[] = []
  @State private busy: boolean = false
  private surface: XComponentController = new XComponentController()
  private camera: CameraPreview = new CameraPreview()
  private ocr: CoreVisionOcrService = new CoreVisionOcrService()
  private timer: number = -1
  private generation: number = 0
  private sampling: boolean = false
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
    this.rgb = []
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
          if (ok) {
            this.timer = setInterval(() => this.sample(false), 500)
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

  private sample(capture: boolean): void {
    if (this.state !== PreviewState.Ready || this.busy || (!capture && this.sampling)) {
      return
    }
    const token = this.generation
    this.sampling = true
    this.busy = capture
    // Serialize live samples, shutter and release so the surface and OCR service
    // cannot be closed under an in-flight recognition request.
    this.pending = this.pending.then(async () => {
      if (this.generation !== token) {
        return
      }
      const frame = await this.camera.frame()
      try {
        const rgb = await centerRgb(frame)
        if (token === this.generation) {
          this.rgb = [rgb.r, rgb.g, rgb.b]
          if (capture) {
            const label = await this.ocr.recognizeFromPixelMap(frame)
            if (token === this.generation) {
              const sample = rgbToLab(rgb.r, rgb.g, rgb.b)
              this.matches(UiServices.match?.(sample, label.text) ?? [], label.status)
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

  private hex(): string {
    return '#' + this.rgb.map((channel: number) => channel.toString(16).padStart(2, '0')).join('').toUpperCase()
  }

  private message(): Resource {
    if (this.state === PreviewState.Denied) {
      return $r('app.string.camera_denied')
    }
    if (this.state === PreviewState.Unavailable) {
      return $r('app.string.camera_unavailable')
    }
    return $r('app.string.reason_camera')
  }

  build() {
    Column({ space: D.gap }) {
      Stack() {
        XComponent({ id: 'filamentPreview', type: XComponentType.SURFACE, controller: this.surface })
          .width('100%').height('100%')
        if (this.state === PreviewState.Ready) {
          Circle().width(96).height(96).fill(Color.Transparent).stroke(Color.White).strokeWidth(6)
          Circle().width(96).height(96).fill(Color.Transparent)
            .stroke(this.rgb.length ? this.hex() : Color.White).strokeWidth(3)
          Column() {
            Text($r('app.string.snap_hint')).fontColor(Color.White).fontSize(D.caption)
              .padding(12).backgroundColor('#99000000').borderRadius(D.pill)
            Blank()
            if (this.rgb.length) {
              Text(this.hex() + '   RGB ' + this.rgb.join(' · ')).fontColor(Color.White)
                .padding(12).backgroundColor('#99000000').borderRadius(D.pill)
            }
          }.padding(D.inset).height('100%')
        } else {
          Column({ space: D.inset }) {
            if (this.state === PreviewState.Starting) {
              LoadingProgress().color(Color.White).width(48).height(48)
            } else {
              Text($r('app.string.snap_title')).fontSize(24).fontWeight(FontWeight.Bold).fontColor(Color.White)
              Text(this.message()).fontColor(Color.White).fontSize(D.body).textAlign(TextAlign.Center)
              Button($r('app.string.enable_camera')).height(D.touch).backgroundColor(D.blue)
                .onClick(() => this.enable())
            }
          }.width('100%').height('100%').padding(24).justifyContent(FlexAlign.Center).backgroundColor('#151D2B')
        }
      }.width('100%').layoutWeight(1).clip(true).borderRadius(D.groupRadius)
      if (this.state === PreviewState.Ready) {
        Button({ type: ButtonType.Circle }) {
          Circle().width(52).height(52).fill(D.blue)
        }.width(68).height(68).backgroundColor(D.card).border({ width: 2, color: D.blue })
          .accessibilityText($r('app.string.shutter')).enabled(!this.busy).onClick(() => this.sample(true))
      }
      Button($r('app.string.manual_search')).height(D.touch).width('100%').fontColor(D.accent)
        .backgroundColor(D.tint).onClick(this.manual)
    }.width('100%').height('100%').padding(D.inset)
  }
}
