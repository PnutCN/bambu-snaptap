// SPDX-License-Identifier: GPL-3.0-or-later
// Only resolved by ets-loader-nfc.mjs. Session doubles model the Promise<void> SDK surface.
globalThis.canIUse = () => true
export const tag = {
  NFC_A: 1,
  NFC_V: 5,
  MIFARE_CLASSIC: 8,
  MIFARE_ULTRALIGHT: 9,
  getMifareClassic: (info) => info.classic,
  getMifareUltralight: (info) => info.ultra,
  getNfcA: (info) => info.a,
  getNfcV: (info) => info.v
}
