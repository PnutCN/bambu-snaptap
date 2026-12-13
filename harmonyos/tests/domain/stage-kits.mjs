// SPDX-License-Identifier: GPL-3.0-or-later
export class UIAbility {
  context = { abilityInfo: { bundleName: 'com.spoolsnaptap.harmony', moduleName: 'entry', name: 'EntryAbility' } }
}

export const tag = { NFC_A: 1, NFC_V: 4, on() {}, off() {} }
export const nfcController = { isNfcOpen() { return true } }
export const hilog = { warn() {}, error() {} }
