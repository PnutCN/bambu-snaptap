// SPDX-License-Identifier: GPL-3.0-or-later
import { utf8 } from '../Bytes'
import type { FilamentWriteProfile } from '../MultiProtocolModels'

// Open formats preserve PA6 and PPA grades, but use the catalog family for PAHT.
export function openMaterial(v: FilamentWriteProfile): string {
  if (v.material === 'PVA') return 'PVA'
  if (v.material.startsWith('PPA-')) return 'PPA'
  if (v.material.startsWith('PA6-')) return 'PA6'
  if (v.category === 'Support Material') return 'SUPP'
  return v.category || baseMaterial(v.material)
}

export function baseMaterial(material: string): string {
  const base = material
    .trim()
    .toUpperCase()
    .replace(/^(RAPID|HYPER) /, '')
    .split(/[ -]/)[0]
    .replace(/\+$/, '')
  return base === 'SUPPORT' ? 'SUPP' : base
}

export function fit(s: string, limit: number): string {
  let out = ''
  for (const c of s) {
    if (utf8(out + c).length > limit) break
    out += c
  }
  return out
}

export function finishCode(material: string, values: number[], fallback: number): number {
  const finishes: string[] = [
    'MATTE',
    'SILK',
    'TRANSLUCENT',
    'SPARKLE',
    'GLOW',
    'CF',
    'GF',
    'WOOD',
    'METAL',
    'MARBLE',
    'AERO',
    'GALAXY'
  ]
  const index = finishes.findIndex((s: string) => material.toUpperCase().includes(s))
  return index < 0 || values[index] === 0 ? fallback : values[index]
}
