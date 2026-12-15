// SPDX-License-Identifier: GPL-3.0-or-later
import { preferences } from '@kit.ArkData'
import type { common } from '@kit.AbilityKit'

export const DEFAULT_ECOSYSTEM_ID: string = 'AMS_COMPATIBLE'
export type TagType = 'FUID' | 'CUID'
export type CuidAccessMode = 'REUSABLE_8F0787' | 'FULL_LOCK_07878F' | 'ORIGINAL_878787'

export interface AppSettings {
  selectedEcosystemId: string
  tagType: TagType
  cuidAccessMode: CuidAccessMode
  hapticsEnabled: boolean
  soundEnabled: boolean
  confirmFullLockCuid: boolean
  unsupportedMifareHardware: boolean
}

export function defaultSettings(): AppSettings {
  return {
    selectedEcosystemId: DEFAULT_ECOSYSTEM_ID, tagType: 'FUID', cuidAccessMode: 'REUSABLE_8F0787',
    hapticsEnabled: true, soundEnabled: true, confirmFullLockCuid: true, unsupportedMifareHardware: false
  }
}

function normalized(s: AppSettings): AppSettings {
  const id = typeof s.selectedEcosystemId === 'string' ? s.selectedEcosystemId.trim() : ''
  const mode = s.cuidAccessMode
  return {
    selectedEcosystemId: id || DEFAULT_ECOSYSTEM_ID,
    tagType: s.tagType === 'CUID' ? 'CUID' : 'FUID',
    cuidAccessMode: mode === 'FULL_LOCK_07878F' || mode === 'ORIGINAL_878787' ? mode : 'REUSABLE_8F0787',
    hapticsEnabled: s.hapticsEnabled !== false,
    soundEnabled: s.soundEnabled !== false,
    confirmFullLockCuid: s.confirmFullLockCuid !== false,
    unsupportedMifareHardware: s.unsupportedMifareHardware === true
  }
}

export interface SettingsStore {
  getSettings(): Promise<AppSettings>
  saveSettings(value: AppSettings): Promise<void>
}

export class InMemorySettingsStore implements SettingsStore {
  private settings: AppSettings

  constructor(initial: AppSettings = defaultSettings()) {
    this.settings = normalized(initial)
  }

  async getSettings(): Promise<AppSettings> {
    return normalized(this.settings)
  }

  async saveSettings(value: AppSettings): Promise<void> {
    this.settings = normalized(value)
  }
}

export class HarmonyPreferencesSettingsStore implements SettingsStore {
  private readonly prefs: Promise<preferences.Preferences>

  constructor(context: common.Context) {
    const options: preferences.Options = { name: 'spool_snaptap_settings' }
    this.prefs = preferences.getPreferences(context, options)
  }

  // Copy legacy manual rows once, using the existing settings handle. Never remove the
  // source until the separate ledger preferences have been flushed successfully.
  async migrateManualRecords(context: common.Context): Promise<void> {
    try {
      const old = await this.prefs
      const rows = await old.get('manual', []) as string[]
      if (!rows.length) return
      const target = await preferences.getPreferences(context, { name: 'spool_manual_records' })
      const current = await target.get('manual', []) as string[]
      const merged = current.concat(rows.filter((row: string) => !current.includes(row)))
      await target.put('manual', merged)
      await target.flush()
      await old.delete('manual')
      await old.flush()
    } catch (error) {
      throw new Error('Manual migration failed: ' + (error as Error).message)
    }
  }

  async getSettings(): Promise<AppSettings> {
    try {
      const raw = await (await this.prefs).get('settings', '')
      if (typeof raw !== 'string' || !raw) return defaultSettings()
      try {
        return normalized(JSON.parse(raw) as AppSettings)
      } catch {
        return defaultSettings()
      }
    } catch (error) {
      throw new Error('Unable to read settings')
    }
  }

  async saveSettings(value: AppSettings): Promise<void> {
    try {
      const store = await this.prefs
      await store.put('settings', JSON.stringify(normalized(value)))
      await store.flush()
    } catch (error) {
      throw new Error('Unable to save settings')
    }
  }
}
