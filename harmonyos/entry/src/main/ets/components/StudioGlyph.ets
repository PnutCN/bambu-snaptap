// SPDX-License-Identifier: GPL-3.0-or-later
import { HarmonyDesignTokens as D } from '../theme/HarmonyDesignTokens'

export enum Glyph {
  Snap, Colors, Nfc, Archive, Settings, Down, Next, Back, Close, Check, Success, Info, Warning,
  Search, Tools, Edit, Add, TorchOff, TorchOn, Rescan, Dual, Camera, Palette, Lock, Trash
}

function symbolResource(icon: Glyph): Resource {
  switch (icon) {
    case Glyph.Snap: return $r('sys.symbol.camera_aperture')
    case Glyph.Colors: return $r('sys.symbol.square_grid_2x2')
    case Glyph.Nfc: return $r('sys.symbol.nfc')
    case Glyph.Archive: return $r('sys.symbol.archivebox')
    case Glyph.Settings: return $r('sys.symbol.gearshape')
    case Glyph.Down: return $r('sys.symbol.chevron_down')
    case Glyph.Next: return $r('sys.symbol.chevron_right')
    case Glyph.Back: return $r('sys.symbol.arrow_left')
    case Glyph.Close: return $r('sys.symbol.xmark')
    case Glyph.Check: return $r('sys.symbol.checkmark')
    case Glyph.Success: return $r('sys.symbol.checkmark_circle')
    case Glyph.Info: return $r('sys.symbol.info_circle')
    case Glyph.Warning: return $r('sys.symbol.exclamationmark_triangle')
    case Glyph.Search: return $r('sys.symbol.magnifyingglass')
    case Glyph.Tools: return $r('sys.symbol.slider_horizontal_2')
    case Glyph.Edit: return $r('sys.symbol.square_and_pencil')
    case Glyph.Add: return $r('sys.symbol.plus')
    case Glyph.TorchOff: return $r('sys.symbol.flashlight_off')
    case Glyph.TorchOn: return $r('sys.symbol.flashlight_on')
    case Glyph.Rescan: return $r('sys.symbol.arrow_clockwise')
    case Glyph.Dual: return $r('sys.symbol.circle_on_circle')
    case Glyph.Camera: return $r('sys.symbol.camera')
    case Glyph.Palette: return $r('sys.symbol.paintpalette')
    case Glyph.Lock: return $r('sys.symbol.lock')
    case Glyph.Trash: return $r('sys.symbol.trash')
  }
}

@ComponentV2
export struct StudioGlyph {
  @Require @Param icon: Glyph
  @Param diameter: number = 22
  @Param tint: ResourceColor = D.ink
  @Param selected: boolean = false

  build() {
    SymbolGlyph(symbolResource(this.icon))
      .fontSize(this.diameter + 'vp')
      .fontWeight(this.selected ? FontWeight.Medium : FontWeight.Regular)
      .fontColor([this.tint])
      .accessibilityLevel('no')
  }
}
