// SPDX-License-Identifier: GPL-3.0-or-later
import { HarmonyDesignTokens as D } from '../theme/HarmonyDesignTokens'
import { finishLabel } from './Ecosystems'

function parseCssRgba(raw: string): string {
  const clean = raw.trim().replace('#', '')
  if (clean.length === 8) {
    const r = parseInt(clean.slice(0, 2), 16)
    const g = parseInt(clean.slice(2, 4), 16)
    const b = parseInt(clean.slice(4, 6), 16)
    const a = parseInt(clean.slice(6, 8), 16) / 255
    if (!Number.isNaN(r) && !Number.isNaN(g) && !Number.isNaN(b) && !Number.isNaN(a)) {
      return 'rgba(' + r + ',' + g + ',' + b + ',' + a.toFixed(3) + ')'
    }
  }
  if (clean.length === 6) {
    return '#' + clean.toUpperCase()
  }
  return '#9CA3AF'
}

function swatchBadgeResource(colorType: string, finish: string): Resource | undefined {
  const ct = colorType.toLowerCase()
  if (ct === 'dual') return $r('app.string.swatch_tag_dual')
  if (ct === 'multi') return $r('app.string.swatch_tag_multi')
  if (ct === 'gradient') return $r('app.string.swatch_tag_gradient')
  if (ct === 'clear') return $r('app.string.swatch_tag_clear')
  const f = finish.toLowerCase()
  if (!f || f === 'basic') return undefined
  return finishLabel(f)
}

/**
 * Rich rounded-square filament swatch matching Android SwatchPreview 1:1:
 * - Solid, diagonal dual-color split, multi-color bands, or diagonal gradient
 * - Checkerboard backdrop for clear / translucent filaments
 * - Diagonal specular sheen for silk, metal, sparkle, and galaxy finishes
 * - Compact micro-badge at bottom when boxSize >= 44vp
 */
@ComponentV2
export struct FilamentSwatch {
  @Param colorsHex: string[] = ['9CA3AFFF']
  @Param colorType: string = 'solid'
  @Param finish: string = 'basic'
  @Param alphaValue: number = 255
  @Param boxSize: number = 48
  @Param cornerRadius: number = D.swatchRadius
  @Param showFinishTag: boolean = true
  private settings: RenderingContextSettings = new RenderingContextSettings(true)
  private ctx: CanvasRenderingContext2D = new CanvasRenderingContext2D(this.settings)
  private canvasReady: boolean = false

  @Monitor('colorsHex', 'colorType', 'finish', 'alphaValue', 'boxSize')
  onSwatchParamsChanged(): void {
    this.redraw()
  }

  private redraw(): void {
    if (!this.canvasReady) return
    const ctx = this.ctx
    const w = this.boxSize
    const h = this.boxSize
    ctx.clearRect(0, 0, w, h)

    const ct = this.colorType.toLowerCase()
    const f = this.finish.toLowerCase()
    const isTranslucent = this.alphaValue < 255 || ct === 'clear' || ct === 'translucent'
    const isShiny = f === 'silk' || f === 'metal' || f === 'sparkle' || f === 'galaxy'
    const list = this.colorsHex.length > 0 ? this.colorsHex : ['9CA3AFFF']

    if (isTranslucent) {
      const cell = Math.max(4, w / 6)
      const cols = Math.ceil(w / cell)
      const rows = Math.ceil(h / cell)
      for (let r = 0; r < rows; r++) {
        for (let c = 0; c < cols; c++) {
          ctx.fillStyle = (r + c) % 2 === 0 ? '#F3F4F6' : '#D1D5DB'
          ctx.fillRect(c * cell, r * cell, cell + 0.5, cell + 0.5)
        }
      }
    }

    if (list.length === 1) {
      const raw = list[0].trim().replace('#', '')
      const alphaByte = raw.length === 8 ? parseInt(raw.slice(6, 8), 16) : 255
      if (ct === 'clear' && alphaByte < 14) {
        ctx.fillStyle = 'rgba(255,255,255,0.35)'
      } else {
        ctx.fillStyle = parseCssRgba(list[0])
      }
      ctx.fillRect(0, 0, w, h)
    } else if (list.length === 2 && ct !== 'gradient') {
      ctx.fillStyle = parseCssRgba(list[0])
      ctx.fillRect(0, 0, w, h)
      ctx.fillStyle = parseCssRgba(list[1])
      ctx.beginPath()
      ctx.moveTo(w, 0)
      ctx.lineTo(w, h)
      ctx.lineTo(0, h)
      ctx.closePath()
      ctx.fill()
    } else if (ct === 'gradient') {
      const grad = ctx.createLinearGradient(0, 0, w, h)
      for (let i = 0; i < list.length; i++) {
        grad.addColorStop(i / Math.max(1, list.length - 1), parseCssRgba(list[i]))
      }
      ctx.fillStyle = grad
      ctx.fillRect(0, 0, w, h)
    } else {
      const bandH = h / list.length
      for (let i = 0; i < list.length; i++) {
        ctx.fillStyle = parseCssRgba(list[i])
        ctx.fillRect(0, i * bandH, w, bandH + 1)
      }
    }

    if (isShiny) {
      const sheen = ctx.createLinearGradient(0, 0, w, h)
      sheen.addColorStop(0.0, 'rgba(255,255,255,0.0)')
      sheen.addColorStop(0.48, 'rgba(255,255,255,0.34)')
      sheen.addColorStop(1.0, 'rgba(255,255,255,0.0)')
      ctx.fillStyle = sheen
      ctx.fillRect(0, 0, w, h)
    }
  }

  build() {
    Stack({ alignContent: Alignment.Bottom }) {
      Canvas(this.ctx)
        .width(this.boxSize)
        .height(this.boxSize)
        .onReady(() => {
          this.canvasReady = true
          this.redraw()
        })
      if (this.showFinishTag && this.boxSize >= 44 && swatchBadgeResource(this.colorType, this.finish) !== undefined) {
        Text(swatchBadgeResource(this.colorType, this.finish)!)
          .fontSize(10)
          .fontWeight(FontWeight.Medium)
          .fontColor('#FFFFFF')
          .maxLines(1)
          .textOverflow({ overflow: TextOverflow.Ellipsis })
          .padding({ left: 4, right: 4, top: 1, bottom: 1 })
          .margin({ bottom: 2, left: 2, right: 2 })
          .backgroundColor('#9E000000')
          .borderRadius(4)
      }
    }
    .width(this.boxSize)
    .height(this.boxSize)
    .borderRadius(this.cornerRadius)
    .clip(true)
    .border({ width: 0.5, color: D.divider })
  }
}
