// SPDX-License-Identifier: GPL-3.0-or-later
import { tag } from '@kit.ConnectivityKit'
import type { BusinessError } from '@kit.BasicServicesKit'
import type { TagIo } from './MifareTagIo'

export function failure(e: BusinessError): Error {
  if (e.code === 3100201) return new Error('NFC session unavailable (3100201)')
  if (e.code === 3100204) return new Error('NFC communication failed (3100204)')
  return e
}

export class HarmonySession implements TagIo {
  readonly uid: Uint8Array
  protected session: tag.TagSession
  private connected: boolean = false
  constructor(info: tag.TagInfo, session: tag.TagSession) {
    this.uid = new Uint8Array(info.uid)
    this.session = session
  }
  async connect(): Promise<void> {
    try {
      this.session.connect()
      this.connected = true
    } catch (e) {
      throw failure(e as BusinessError)
    }
  }
  async close(): Promise<void> {
    if (!this.connected) return
    this.connected = false
    try {
      this.session.resetConnection()
    } catch (e) {
      const err = e as BusinessError
      if (err.code !== 3100201 && err.code !== 3100204) throw failure(err)
    }
  }
  protected async exchange(b: Uint8Array): Promise<Uint8Array> {
    try {
      return new Uint8Array(await this.session.transmit(Array.from(b)))
    } catch (e) {
      throw failure(e as BusinessError)
    }
  }
}
