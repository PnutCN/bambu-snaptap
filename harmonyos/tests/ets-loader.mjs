// SPDX-License-Identifier: GPL-3.0-or-later
import { existsSync, readFileSync } from 'node:fs'
import { registerHooks, stripTypeScriptTypes } from 'node:module'

// Keep Harmony Kit substitutions confined to Node. SQL runs against an actual SQLite engine.
registerHooks({
  resolve(specifier, context, nextResolve) {
    if (specifier === '@kit.ArkData') {
      return { shortCircuit: true, url: new URL('./domain/ark-data.mjs', import.meta.url).href }
    }
    if (['@kit.AbilityKit', '@kit.ArkUI', '@kit.BasicServicesKit', '@kit.ConnectivityKit',
      '@kit.PerformanceAnalysisKit', '@kit.ArkTS', '@kit.CoreVisionKit', '@kit.ImageKit',
      '@kit.CameraKit'].includes(specifier)) {
      return { shortCircuit: true, url: new URL('./domain/stage-kits.mjs', import.meta.url).href }
    }
    if (specifier.startsWith('.') && context.parentURL?.startsWith('file:')) {
      const file = new URL(specifier + '.ets', context.parentURL)
      if (existsSync(file)) return { shortCircuit: true, url: file.href }
    }
    return nextResolve(specifier, context)
  },
  load(url, context, nextLoad) {
    if (!url.endsWith('.ets')) return nextLoad(url, context)
    const source = stripTypeScriptTypes(readFileSync(new URL(url), 'utf8')
      .replace(/@ObservedV2\s+|@Trace\s+/g, ''), { mode: 'transform', sourceUrl: url })
    return { shortCircuit: true, format: 'module', source }
  }
})
