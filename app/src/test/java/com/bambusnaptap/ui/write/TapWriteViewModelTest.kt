// SPDX-License-Identifier: GPL-3.0-or-later
package com.bambusnaptap.ui.write

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import com.bambusnaptap.data.SettingsDataStore
import com.bambusnaptap.nfc.protocols.MultiProtocolWriteConfig
import com.bambusnaptap.nfc.protocols.MultiProtocolWriteOutcome
import com.bambusnaptap.nfc.protocols.PrinterEcosystem
import com.bambusnaptap.nfc.protocols.adapters.AnycubicAceProtocolAdapter
import com.bambusnaptap.nfc.protocols.ntag.FakeNtagTagIo
import com.bambusnaptap.nfc.protocols.opentag3d.sampleVariant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class TapWriteViewModelTest {
    private val protocol = PrinterEcosystem.ANYCUBIC_ACE
    private var settingsGate: CompletableDeferred<Unit>? = null
    private val settings = object : DataStore<Preferences> {
        override val data = flow {
            settingsGate?.await()
            emit(emptyPreferences())
        }
        override suspend fun updateData(transform: suspend (Preferences) -> Preferences) = error("unexpected edit")
    }

    private fun withSheet(test: suspend TestScope.(TapWriteViewModel) -> Unit) = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        try {
            val vm = TapWriteViewModel(SettingsDataStore(settings), dispatcher) { error("unexpected hardware access") }
            vm.openForVariant(sampleVariant, protocol)
            runCurrent()
            assertEquals(TapWriteStage.READY_TO_TAP, vm.uiState.value.stage)
            test(vm)
            advanceUntilIdle()
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test fun queuedTagCannotWriteAfterDismissSuspendsWithMutexHeld() = withSheet { vm ->
        val spool = vm.uiState.value.protocolWrite!!.spoolId
        settingsGate = CompletableDeferred()
        vm.dismiss()
        runCurrent()
        var writes = 0
        val queued = launch {
            vm.onProtocolTag(protocol, "AA", spool) { state, _, _ ->
                writes++
                state.protocolWrite!!
            }
        }
        runCurrent()
        assertFalse(queued.isCompleted)
        assertEquals(TapWriteStage.READY_TO_TAP, vm.uiState.value.stage)
        settingsGate!!.complete(Unit)
        queued.join()
        assertEquals(0, writes)
        assertEquals(TapWriteStage.CLOSED, vm.uiState.value.stage)
    }

    @Test fun dismissDuringSuspendedPreflightRevokesWritesAndPreventsStaleUi() = withSheet { vm ->
        val io = FakeNtagTagIo()
        val spool = vm.uiState.value.protocolWrite!!.spoolId
        val gate = CompletableDeferred<Unit>()
        val writer = launch {
            vm.onProtocolTag(protocol, io.uidHex, spool) { state, _, beforeFirstWrite ->
                gate.await()
                val config = MultiProtocolWriteConfig(protocol, sampleVariant, beforeFirstWrite = beforeFirstWrite)
                assertTrue(AnycubicAceProtocolAdapter.writeIo(io, config) is MultiProtocolWriteOutcome.Error)
                state.protocolWrite!!
            }
        }
        runCurrent()
        assertEquals(TapWriteStage.WRITING, vm.uiState.value.stage)
        vm.dismiss()
        gate.complete(Unit)
        writer.join()
        runCurrent()
        assertEquals(TapWriteStage.CLOSED, vm.uiState.value.stage)
        assertEquals(0, io.writeCount)
        vm.openForVariant(sampleVariant, protocol)
        runCurrent()
        vm.onProtocolTag(protocol, io.uidHex, spool) { _, _, _ -> throw AssertionError("stale reader") }
        assertNotEquals(spool, vm.uiState.value.protocolWrite!!.spoolId)
    }

    @Test fun onlyExplicitSameUidRetapCanConsumeConsentOnce() = withSheet { vm ->
        val spool = vm.uiState.value.protocolWrite!!.spoolId
        val attempts = mutableListOf<Boolean>()
        suspend fun tap(uid: String = "AA") {
            vm.onProtocolTag(protocol, uid, spool) { state, allowed, _ ->
                attempts += allowed
                val session = state.protocolWrite!!
                assertNull(session.overwrite)
                if (allowed) session // Even if writing fails, another attempt needs fresh consent.
                else session.copy(overwrite = MultiProtocolWriteOutcome.RequiresOverwriteConfirmation(uid, "Type 2"))
            }
        }
        fun decide(arm: Boolean) = vm.decideProtocolOverwrite(vm.uiState.value.protocolWrite!!, arm)
        tap()
        tap()
        assertEquals(listOf(false), attempts)
        decide(false)
        tap()
        decide(true)
        tap("BB")
        assertNull(vm.uiState.value.protocolWrite!!.overwrite)
        tap()
        decide(true)
        advanceTimeBy(10_001)
        assertNull(vm.uiState.value.protocolWrite!!.overwrite)
        tap()
        decide(true)
        tap()
        tap()
        assertEquals(listOf(false, false, false, false, true, false), attempts)
        decide(true)
        vm.dismiss()
        runCurrent()
        assertNull(vm.uiState.value.protocolWrite)
    }

    @Test fun invalidWeightAndPickerPreventWrites() = withSheet { vm ->
        val session = vm.uiState.value.protocolWrite!!
        suspend fun tap() = vm.onProtocolTag(protocol, "AA", session.spoolId) { _, _, _ ->
            throw AssertionError("unexpected write")
        }
        vm.editProtocolWrite(session.copy(weight = "0"))
        tap()
        vm.editProtocolWrite(session)
        vm.showEcosystemPicker(true)
        tap()
        assertEquals(TapWriteStage.READY_TO_TAP, vm.uiState.value.stage)
    }
}
