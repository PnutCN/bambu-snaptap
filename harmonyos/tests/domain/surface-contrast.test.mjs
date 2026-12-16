// SPDX-License-Identifier: GPL-3.0-or-later
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'

function luminance(hex) {
  const channels = hex.slice(1).match(/../g).map(pair => parseInt(pair, 16) / 255)
  const [r, g, b] = channels.map(c => c <= 0.04045 ? c / 12.92 : ((c + 0.055) / 1.055) ** 2.4)
  return 0.2126 * r + 0.7152 * g + 0.0722 * b
}

for (const mode of ['base', 'dark']) {
  test(mode + ' studio labels retain AA contrast on cards, gradients and controls', () => {
    const file = new URL('../../entry/src/main/resources/' + mode + '/element/color.json', import.meta.url)
    const colors = Object.fromEntries(JSON.parse(readFileSync(file, 'utf8')).color.map(c => [c.name, c.value]))
    if (mode === 'dark') assert.equal(colors.canvas, '#000000')
    const labels = ['ink', 'muted', 'tertiary', 'brand_text']
    const pairs = ['card', 'canvas', 'surface_mist', 'neutral_tint', 'brand_tint']
      .flatMap(bg => labels.map(fg => [fg, bg]))
    pairs.push(['brand_on', 'brand'], ['warning_text', 'warning_tint'], ['danger_text', 'danger_tint'],
      ['info_text', 'info_tint'], ['disabled_ink', 'disabled_fill'])
    for (const [fg, bg] of pairs) {
      const a = luminance(colors[fg])
      const b = luminance(colors[bg])
      const ratio = (Math.max(a, b) + 0.05) / (Math.min(a, b) + 0.05)
      assert.ok(ratio >= 4.5, fg + ' on ' + bg + ' = ' + ratio)
    }
  })
}
