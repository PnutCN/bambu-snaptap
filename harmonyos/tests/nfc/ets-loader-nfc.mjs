// SPDX-License-Identifier: GPL-3.0-or-later
import { registerHooks, stripTypeScriptTypes } from 'node:module'
import { readFileSync, existsSync } from 'node:fs'
registerHooks({
  resolve(spec, ctx, next) {
    if (spec === '@kit.ConnectivityKit')
      return { url: new URL('./kit.mjs', import.meta.url).href, shortCircuit: true }
    if (spec.startsWith('.') && ctx.parentURL?.endsWith('.ets')) {
      const url = new URL(spec + '.ets', ctx.parentURL)
      if (existsSync(url)) return { url: url.href, shortCircuit: true }
    }
    return next(spec, ctx)
  },
  load(url, ctx, next) {
    if (!url.endsWith('.ets')) return next(url, ctx)
    const src = readFileSync(new URL(url), 'utf8')
    return {
      source: stripTypeScriptTypes(src, { mode: 'transform', sourceUrl: url }),
      format: 'module',
      shortCircuit: true
    }
  }
})
