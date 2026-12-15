// SPDX-License-Identifier: GPL-3.0-or-later
import { WriteSessionView } from '../app/WriteSession'
import { WriteDraft, AppSettings, FilamentVariant, WriteIntents, HardwareState, VariantCapacity } from './UiModels'
import { SheetPanel } from './Shared'
import { TapWriteWorkbench } from './TapWriteWorkbench'

@ComponentV2
export struct TapWriteSheet {
  @Require @Param variant: FilamentVariant
  @Require @Param settings: AppSettings
  @Require @Param intents: WriteIntents
  @Require @Param session: WriteSessionView
  @Require @Param draft: WriteDraft
  @Event device: () => void = () => {}
  @Param hardware: HardwareState = HardwareState.Unknown
  @Param capacity: VariantCapacity | undefined = undefined
  @Param closest: FilamentVariant | undefined = undefined

  build() {
    SheetPanel({
      title: $r('app.string.studio_workbench'), ownsScroll: false,
      closeEnabled: this.session.canDismissHost && !this.draft.saving, close: () => this.intents.close()
    }) {
      TapWriteWorkbench({ device: () => this.device(), variant: this.variant, settings: this.settings, intents: this.intents,
        session: this.session, draft: this.draft, hardware: this.hardware, capacity: this.capacity, closest: this.closest })
    }
  }
}
