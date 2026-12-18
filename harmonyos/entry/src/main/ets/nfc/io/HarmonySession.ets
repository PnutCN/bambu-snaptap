// SPDX-License-Identifier: GPL-3.0-or-later
import { tag } from '@kit.ConnectivityKit'
import type { BusinessError } from '@kit.BasicServicesKit'
import type { OverwriteConsent } from './OverwriteGuard'
import type { TagIo } from './MifareTagIo'

export function failure(e: BusinessError): Error {
  if (e.code === 3100201) return new Error('NFC session unavailable (3100201)')
  if (e.code === 3100204) return new Error('NFC communication failed (3100204)')
  return e
}

export class HarmonySession implements TagIo {
  readonly uid: Uint8Array
  protected session: tag.TagSession
  guard?: OverwriteConsent

  protected assertCurrent(): void {
    if (this.guard?.isCurrent && !this.guard.isCurrent()) throw new Error('Cancelled')
  }

  // Persistence may yield. The driver must call commitRf synchronously after this returns.
  protected async prepareMutation(): Promise<void> {
    this.assertCurrent()
    await this.guard?.beforeWrite?.()
    this.assertCurrent()
  }

  private connected: boolean = false
  constructor(info: tag.TagInfo, session: tag.TagSession) {
    if (canIUse('SystemCapability.Communication.NFC.Tag')) {
      this.uid = new Uint8Array(info.uid)
      this.session = session
    } else throw new Error('NFC unavailable')
  }
  async connect(): Promise<void> {
    if (canIUse('SystemCapability.Communication.NFC.Tag')) {
      try {
        this.assertCurrent()
        this.session.connect()
        this.connected = true
        try {
          if (typeof this.session.setTimeout === 'function') this.session.setTimeout(1000)
        } catch {
          // Best-effort RF transceive timeout; keep connection open if driver rejects setTimeout.
        }
      } catch (e) {
        throw failure(e as BusinessError)
      }
    } else throw new Error('NFC unavailable')
  }
  async close(): Promise<void> {
    if (canIUse('SystemCapability.Communication.NFC.Tag')) {
      if (!this.connected) return
      this.connected = false
      try {
        this.session.resetConnection()
      } catch (e) {
        const err = e as BusinessError
        if (err.code !== 3100201 && err.code !== 3100204) throw failure(err)
      }
    } else throw new Error('NFC unavailable')
  }
  protected async exchange(b: Uint8Array): Promise<Uint8Array> {
    if (canIUse('SystemCapability.Communication.NFC.Tag')) {
      try {
        this.assertCurrent()
        const data = await this.session.transmit(Array.from(b))
        this.assertCurrent()
        return new Uint8Array(data)
      } catch (e) {
        throw failure(e as BusinessError)
      }
    } else throw new Error('NFC unavailable')
  }
}
