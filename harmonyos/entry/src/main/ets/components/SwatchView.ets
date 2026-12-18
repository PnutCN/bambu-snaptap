// SPDX-License-Identifier: GPL-3.0-or-later
import { HarmonyDesignTokens as D } from '../theme/HarmonyDesignTokens'
import { finishLabel } from './Ecosystems'
import { filamentColor, FilamentColor } from './StudioPresentation'
import { StudioAppearance, UiServices } from './UiModels'

type VisualMode = 'empty' | 'hero' | 'sample' | 'mini'
const TURN: number = Math.PI * 2

class StrandPainter {
  private c: CanvasRenderingContext2D
  private dark: boolean
  private finish: string
  private colors: FilamentColor[]
  private type: string

  constructor(c: CanvasRenderingContext2D, dark: boolean, finish: string, colors: FilamentColor[], type: string) {
    this.c = c
    this.dark = dark
    this.finish = finish
    this.colors = colors
    this.type = type
  }

  private ellipse(x: number, y: number, a: number, b: number, fill: string, stroke: string = '', line: number = 1): void {
    const c = this.c
    c.beginPath()
    c.ellipse(x, y, a, b, 0, 0, TURN)
    if (fill) {
      c.fillStyle = fill
      c.fill()
    }
    if (stroke) {
      c.lineWidth = line
      c.strokeStyle = stroke
      c.stroke()
    }
  }

  private backing(w: number, h: number): void {
    const c = this.c
    const list = this.colors
    if (!list.length) {
      c.fillStyle = this.dark ? '#33413D' : '#EAF0ED'
      c.fillRect(0, 0, w, h)
      c.lineWidth = 3
      c.strokeStyle = this.dark ? '#54645E' : '#C6D3CE'
      for (let x = -h; x < w; x += 9) {
        c.beginPath()
        c.moveTo(x, h)
        c.lineTo(x + h, 0)
        c.stroke()
      }
      return
    }
    if (this.type === 'clear' || this.type === 'translucent' || this.finish === 'translucent' ||
      list.some((item: FilamentColor) => item.translucent)) {
      c.fillStyle = this.dark ? '#33413D' : '#EAF0ED'
      c.fillRect(0, 0, w, h)
      c.fillStyle = this.dark ? '#54645E' : '#C6D3CE'
      for (let y = 0; y < h; y += 6) {
        for (let x = y % 12 ? 0 : 6; x < w; x += 12) c.fillRect(x, y, 6, 6)
      }
    }
    if (list.length > 1 && this.type === 'gradient') {
      const grad = c.createLinearGradient(0, h, w, 0)
      list.forEach((color: FilamentColor, i: number) => grad.addColorStop(i / (list.length - 1), color.css))
      c.fillStyle = grad
    } else if (list.length > 1 && (this.type === 'dual' || this.type === 'multi')) {
      // Disjoint stripes avoid painting one translucent color over another.
      const step = Math.max(4, h / Math.min(12, list.length * 2))
      const n = this.type === 'dual' ? 2 : list.length
      for (let i = 0; i * step < h + w * 0.213; i++) {
        c.fillStyle = list[i % n].css
        c.beginPath()
        c.moveTo(0, i * step)
        c.lineTo(w, i * step - w * 0.213)
        c.lineTo(w, (i + 1) * step - w * 0.213)
        c.lineTo(0, (i + 1) * step)
        c.fill()
      }
      return
    } else {
      c.fillStyle = list[0].css
    }
    c.fillRect(0, 0, w, h)
  }

  private texture(w: number, h: number): void {
    const c = this.c
    const f = this.finish
    if (f === 'silk' || f === 'metal') {
      const half = f === 'silk' ? 0.08 : 0.035
      for (const x of f === 'silk' ? [0.42] : [0.25, 0.54]) {
        const light = c.createLinearGradient(0, 0, w, h * 0.35)
        light.addColorStop(x - half, 'rgba(255,255,255,0)')
        light.addColorStop(x, f === 'metal' ? 'rgba(205,235,255,0.16)' : 'rgba(255,255,255,0.16)')
        light.addColorStop(x + half, 'rgba(255,255,255,0)')
        c.fillStyle = light
        c.fillRect(0, 0, w, h)
      }
    } else if (f === 'galaxy' || f === 'sparkle' || f === 'cf' || f === 'gf') {
      for (let i = 0; i < (f === 'sparkle' ? 6 : 12); i++) {
        const x = (i * 37 + 17) % 89 / 100 * w
        const y = (i * 53 + 13) % 97 / 100 * h
        if (f === 'cf' || f === 'gf') {
          c.strokeStyle = f === 'cf' ? 'rgba(0,0,0,0.18)' : 'rgba(255,255,255,0.16)'
          c.lineWidth = 0.9
          c.beginPath()
          c.moveTo(x, y)
          c.lineTo(x + 5, y - (i % 3))
          c.stroke()
        } else this.ellipse(x, y, 1, 1, 'rgba(255,255,255,0.65)')
      }
    } else if (f === 'marble' || f === 'wood') {
      c.strokeStyle = f === 'wood' ? 'rgba(73,38,12,0.18)' : 'rgba(135,139,137,0.46)'
      c.lineWidth = 1
      for (let i = 0; i < (f === 'wood' ? 2 : 3); i++) {
        const y = h * (0.29 + 0.29 * i)
        c.beginPath()
        c.moveTo(0, y)
        c.bezierCurveTo(w * 0.35, y - 14, w * 0.56, y + (f === 'wood' ? 0 : 12), w, y - 16)
        c.stroke()
      }
    } else if (f === 'glow') {
      c.strokeStyle = 'rgba(235,255,230,0.65)'
      c.lineWidth = 2
      c.strokeRect(2, 2, w - 4, h - 4)
    }
  }

  private wind(w: number, h: number, spool: boolean): void {
    const c = this.c
    this.backing(w, h)
    const soft = this.finish === 'matte' || this.finish === 'aero'
    if (!spool) {
      c.save()
      c.beginPath()
      c.rect(0, 0, w, h)
      const sheen = c.createLinearGradient(0, 0, w, h * 0.6)
      sheen.addColorStop(0, 'rgba(0,0,0,0.10)')
      sheen.addColorStop(0.28, soft ? 'rgba(255,255,255,0.05)' : 'rgba(255,255,255,0.21)')
      sheen.addColorStop(0.52, 'rgba(255,255,255,0)')
      sheen.addColorStop(0.84, 'rgba(0,0,0,0.12)')
      sheen.addColorStop(1, 'rgba(255,255,255,0.04)')
      c.fillStyle = sheen
      c.fillRect(0, 0, w, h)
      c.clip()
    }
    const count = spool ? 24 : Math.min(64, Math.ceil((h + w * 0.28) / 3.5))
    for (let i = 0; i < count; i++) {
      for (let edge = 0; edge < 2; edge++) {
        c.lineWidth = edge ? 0.8 : 1
        c.strokeStyle = edge ? (soft ? 'rgba(255,255,255,0.04)' : 'rgba(255,255,255,0.16)') : 'rgba(0,0,0,0.12)'
        c.beginPath()
        if (spool) {
          const t = i / count
          c.ellipse(56 + t * 48 + edge, 56 + t * 17, this.finish === 'flexible' ? 30 : 32, 43, 0, 1.18, 4.53)
        } else {
          const y = i * (h + w * 0.28) / count + edge
          c.moveTo(0, y)
          c.bezierCurveTo(w * 0.28, y - w * 0.12, w * 0.62, y - w * 0.08, w, y - w * 0.28)
        }
        c.stroke()
      }
    }
    this.texture(w, h)
    if (!spool) {
      c.restore()
      return
    }
    const grad = c.createLinearGradient(32, 18, 70, 114)
    grad.addColorStop(0, soft ? 'rgba(255,255,255,0.04)' : 'rgba(255,255,255,0.16)')
    grad.addColorStop(0.48, 'rgba(255,255,255,0)')
    grad.addColorStop(1, 'rgba(0,0,0,0.18)')
    c.fillStyle = grad
    c.fillRect(0, 0, w, h)
  }

  hero(empty: boolean): void {
    const c = this.c
    const flange = this.dark ? '#42504C' : '#D9E3DF'
    const wall = this.dark ? '#24312E' : '#97ABA4'
    const rim = this.dark ? '#97ACA5' : '#70827C'
    for (let i = 0; i < 5; i++) this.ellipse(80, 115, 60 - i * 5, 11 - i, this.dark ? 'rgba(0,0,0,0.08)' : 'rgba(0,0,0,0.04)')
    this.ellipse(53, 55, 39, 50, wall, rim)
    this.ellipse(57, 56, 39, 50, flange, rim)
    this.ellipse(57, 56, 34, 45, wall)
    c.save()
    c.beginPath()
    c.ellipse(57, 56, 32, 43, 0, 1.3, 4.45)
    c.ellipse(102, 72, 32, 43, 0, 4.45, TURN + 1.3)
    c.closePath()
    c.strokeStyle = '#BACAC5'
    c.lineWidth = 2
    c.stroke()
    c.clip()
    if (empty) {
      c.fillStyle = wall
      c.fillRect(0, 0, 160, 128)
      c.beginPath()
      c.ellipse(57, 56, 14, 19, 0, 1.3, 4.45)
      c.ellipse(102, 72, 14, 19, 0, 4.45, TURN + 1.3)
      c.fillStyle = flange
      c.fill()
    } else this.wind(160, 128, true)
    if (this.finish === 'glow') this.ellipse(102, 72, 31, 42, '', '#ECFFDD', 2)
    c.restore()
    if (empty) {
      c.beginPath()
      c.moveTo(77, 81)
      c.bezierCurveTo(71, 123, 42, 86, 5, 119)
      c.strokeStyle = this.dark ? '#63E4BA' : '#006A50'
      c.lineWidth = 3
      c.stroke()
    }
    this.ellipse(98, 71, 35.5, 46.5, '', wall, 7)
    this.ellipse(102, 72, 35.5, 46.5, '', flange, 7)
    this.ellipse(102, 72, 39, 50, '', rim)
    this.ellipse(102, 72, 32, 43, '', wall, 1.2)
    for (let i = 0; i < 3; i++) {
      const angle = i * TURN / 3 - 1.28
      c.beginPath()
      c.moveTo(102, 72)
      c.lineTo(102 + 35 * Math.cos(angle), 72 + 46 * Math.sin(angle))
      c.lineWidth = 8
      c.strokeStyle = flange
      c.stroke()
    }
    this.ellipse(102, 72, 17, 22, flange, wall)
    this.ellipse(102, 72, 10, 13, wall, rim)
    this.ellipse(103, 74, 8.5, 11, this.dark ? '#0B1312' : '#384942')
    for (const radius of [37, 15]) {
      c.beginPath()
      c.ellipse(102, 72, radius, radius * 1.27, 0, 3.1, 4.95)
      c.lineWidth = 2
      c.strokeStyle = 'rgba(255,255,255,0.56)'
      c.stroke()
    }
  }

  sample(w: number, h: number): void {
    this.wind(w, h, false)
  }
}

@ComponentV2
export struct FilamentVisual {
  @Param mode: VisualMode = 'sample'
  @Param variantId: string = ''
  @Param colorsHex: string[] = []
  @Param colorType: string = 'solid'
  @Param finish: string = 'basic'
  @Param alphaValue: number = 255
  @Param visualWidth: Length = 64
  @Param visualHeight: number = 64
  @Param radius: number = D.swatchRadius
  @Local private appearance: StudioAppearance = UiServices.appearance
  @Local private failed: boolean = false
  private ctx: CanvasRenderingContext2D = new CanvasRenderingContext2D(new RenderingContextSettings(true))
  private ready: boolean = false
  private paintKey: string = ''

  @Monitor('variantId', 'colorsHex', 'colorType', 'finish', 'alphaValue', 'mode', 'appearance.dark', 'visualHeight', 'visualWidth')
  redraw(): void {
    if (!this.ready) return
    const c = this.ctx
    const w = c.width
    const h = c.height
    if (w <= 0 || h <= 0) return
    const next = [this.variantId, this.mode, this.colorsHex.join(','), this.colorType, this.finish,
      String(this.alphaValue), String(this.appearance.dark), String(w), String(h)].join('|')
    if (this.paintKey === next) return
    const colors: FilamentColor[] = []
    for (const hex of this.colorsHex) {
      const parsed = filamentColor(hex, this.alphaValue)
      if (parsed) colors.push(parsed)
    }
    this.failed = false
    c.clearRect(0, 0, w, h)
    c.save()
    try {
      const painter = new StrandPainter(c, this.appearance.dark, this.finish, colors, this.colorType)
      if (this.mode === 'hero' || this.mode === 'empty') {
        const scale = Math.min(w / 160, h / 128)
        c.translate((w - 160 * scale) / 2, (h - 128 * scale) / 2)
        c.scale(scale, scale)
        painter.hero(this.mode === 'empty')
      } else painter.sample(w, h)
      this.paintKey = next
    } catch {
      this.failed = true
    } finally {
      c.restore()
    }
  }

  build() {
    Stack() {
      Canvas(this.ctx).width('100%').height('100%')
        .onReady(() => {
          this.ready = true
          this.paintKey = ''
          this.redraw()
        }).onAreaChange(() => this.redraw())
      if (this.failed || this.mode !== 'empty' && !this.colorsHex.some((hex: string) => !!filamentColor(hex))) {
        Column() {
          if (this.failed) {
            Row() {
              ForEach(this.colorsHex, (hex: string) => {
                Column().layoutWeight(1).height(16).backgroundColor(filamentColor(hex, this.alphaValue)?.argb ?? D.neutralTint)
              }, (hex: string, index: number) => index + '-' + hex)
            }.width('100%')
          }
          Text(this.failed ? finishLabel(this.finish) : $r('app.string.studio_unknown_color'))
            .fontSize(D.micro).fontColor(D.ink).backgroundColor(D.card).borderRadius(4).padding(2)
        }
      }
    }.width(this.visualWidth).height(this.visualHeight).borderRadius((this.mode === 'hero' || this.mode === 'empty') ? 0 : this.radius)
      .clip(true).border({ width: (this.mode === 'hero' || this.mode === 'empty') ? 0 : 0.5, color: D.edge,
        radius: (this.mode === 'hero' || this.mode === 'empty') ? 0 : this.radius })
      .accessibilityText(finishLabel(this.finish))
  }
}

@ComponentV2
export struct SwatchDot {
  @Require @Param hex: string
  @Param diameter: number = 18
  @Param alphaValue: number = 255

  build() {
    Stack() {
      Column().width('100%').height('100%').backgroundColor(filamentColor(this.hex, this.alphaValue)?.argb ?? D.neutralTint)
    }.width(this.diameter).height(this.diameter).borderRadius(D.pill).clip(true).backgroundColor(D.neutralTint)
      .border({ width: 1, color: D.outline, radius: D.pill }).accessibilityText(this.hex)
  }
}

// Adapter for existing catalog, workbench and ledger surfaces.
@ComponentV2
export struct FilamentSwatch {
  @Param colorsHex: string[] = []
  @Param colorType: string = 'solid'
  @Param finish: string = 'basic'
  @Param alphaValue: number = 255
  @Param boxSize: number = 48
  @Param cornerRadius: number = D.swatchRadius
  @Param showFinishTag: boolean = true
  @Param variantId: string = ''

  build() {
    FilamentVisual({ variantId: this.variantId, mode: this.boxSize <= 48 ? 'mini' : 'sample',
      colorsHex: this.colorsHex, colorType: this.colorType, finish: this.finish, alphaValue: this.alphaValue,
      visualWidth: this.boxSize, visualHeight: this.boxSize, radius: this.cornerRadius })
  }
}
