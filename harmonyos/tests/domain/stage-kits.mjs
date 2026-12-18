// SPDX-License-Identifier: GPL-3.0-or-later
import { tag as nfc } from '../nfc/kit.mjs'

globalThis.canIUse = () => true
export const util = {
  TextDecoder: { create: encoding => ({ decodeToString: bytes => new TextDecoder(encoding).decode(bytes) }) }
}
export class UIAbility {
  context = { abilityInfo: { bundleName: 'com.pinate.spoolsnaptap', moduleName: 'entry', name: 'EntryAbility' } }
}
export const ConfigurationConstant = {
  ColorMode: { COLOR_MODE_NOT_SET: -1, COLOR_MODE_DARK: 0, COLOR_MODE_LIGHT: 1 }
}

export const tag = { ...nfc, on() {}, off() {} }
export const nfcController = {
  NfcState: { STATE_OFF: 1, STATE_TURNING_ON: 2, STATE_ON: 3, STATE_TURNING_OFF: 4 },
  on() {},
  off() {},
  isNfcOpen() { return true },
  isNfcSupported() { return true }
}
export const hilog = { warn() {}, error() {} }
export const image = { PixelMapFormat: { RGBA_8888: 3, BGRA_8888: 4 } }
export const camera = {}
export const textRecognition = {}
export const common = {}
export const window = {
  Orientation: { AUTO_ROTATION: 5 },
  AvoidAreaType: { TYPE_SYSTEM: 0, TYPE_CUTOUT: 1, TYPE_NAVIGATION_INDICATOR: 4 }
}
export const LengthMetrics = { vp: value => value }
export const AppStorageV2 = { connect: (_type, _key, create) => create() }
export const display = {
  FoldStatus: { FOLD_STATUS_HALF_FOLDED: 3 },
  getDisplayByIdSync() { return this.getDefaultDisplaySync() },
  isFoldable() { return false },
  getFoldStatus() { return 0 },
  getDefaultDisplaySync() { return { rotation: 0 } },
  getCurrentFoldCreaseRegion() { return { creaseRects: [] } },
  on() {},
  off() {}
}
export const deviceInfo = { sdkApiVersion: 26 }
