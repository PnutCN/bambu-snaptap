// SPDX-License-Identifier: GPL-3.0-or-later
import type { audio } from '@kit.AudioKit'
import { deviceInfo } from '@kit.BasicServicesKit'

export function sliderHapticsAvailable(): boolean {
  return deviceInfo.sdkApiVersion >= 18
}

// Enable native API 18+ slider tactile detents (backed by ohos.permission.VIBRATE).
export class SliderFeedback implements AttributeModifier<SliderAttribute> {
  private enabled: boolean
  constructor(enabled: boolean) {
    this.enabled = enabled
  }

  applyNormalAttribute(instance: SliderAttribute): void {
    if (deviceInfo.sdkApiVersion >= 18) {
      try {
        instance.enableHapticFeedback(this.enabled)
      } catch {
        // Ignore on emulators or firmware variants that omit slider haptics.
      }
    }
  }
}

let confirmationPlaying: boolean = false

// A short, gently tapered local confirmation tone using modern callback-driven AudioRenderer
// (on('writeData') + AudioDataCallbackResult, zero deprecated AudioRenderer.write usage).
// Audio errors never change the RF outcome.
export async function playConfirmation(): Promise<void> {
  if (confirmationPlaying || !canIUse('SystemCapability.Multimedia.Audio.Core') ||
    !canIUse('SystemCapability.Multimedia.Audio.Renderer')) {
    return
  }
  confirmationPlaying = true
  let renderer: audio.AudioRenderer | undefined
  let timeoutId: number = -1
  let writeCallback: ((buffer: ArrayBuffer) => audio.AudioDataCallbackResult) | undefined
  try {
    const sound = await import('@kit.AudioKit')
    renderer = await sound.audio.createAudioRenderer({
      streamInfo: {
        samplingRate: sound.audio.AudioSamplingRate.SAMPLE_RATE_48000,
        channels: sound.audio.AudioChannel.CHANNEL_1,
        sampleFormat: sound.audio.AudioSampleFormat.SAMPLE_FORMAT_S16LE,
        encodingType: sound.audio.AudioEncodingType.ENCODING_TYPE_RAW
      },
      rendererInfo: {
        usage: sound.audio.StreamUsage.STREAM_USAGE_NOTIFICATION,
        rendererFlags: 0
      }
    })

    const tone = new Int16Array(4800)
    for (let i = 0; i < tone.length; i++) {
      tone[i] = Math.round(3600 * Math.sin(i * Math.PI / tone.length) * Math.sin(2 * Math.PI * 880 * i / 48000))
    }
    const pcmBytes = new Uint8Array(tone.buffer)
    let offset = 0
    let completed = false
    let resolveDone: (() => void) | undefined
    const donePromise = new Promise<void>((resolve: () => void) => {
      resolveDone = resolve
    })

    writeCallback = (buffer: ArrayBuffer): audio.AudioDataCallbackResult => {
      if (offset >= pcmBytes.byteLength) {
        completed = true
        resolveDone?.()
        resolveDone = undefined
        return sound.audio.AudioDataCallbackResult.INVALID
      }
      const target = new Uint8Array(buffer)
      const remaining = pcmBytes.byteLength - offset
      const chunkLen = Math.min(target.byteLength, remaining)
      target.set(pcmBytes.subarray(offset, offset + chunkLen))
      if (chunkLen < target.byteLength) {
        target.fill(0, chunkLen)
      }
      offset += chunkLen
      if (offset >= pcmBytes.byteLength) {
        completed = true
        resolveDone?.()
        resolveDone = undefined
      }
      return sound.audio.AudioDataCallbackResult.VALID
    }

    renderer.on('writeData', writeCallback)
    await renderer.start()
    const timeoutPromise = new Promise<void>((resolve: () => void) => {
      timeoutId = setTimeout(() => resolve(), 600)
    })
    await Promise.race([donePromise, timeoutPromise])
    if (completed && renderer.state === sound.audio.AudioState.STATE_RUNNING) {
      try {
        await renderer.drain()
      } catch {
        // Ignore drain failures if audio focus was interrupted.
      }
    }
    if (renderer.state === sound.audio.AudioState.STATE_RUNNING || renderer.state === sound.audio.AudioState.STATE_PAUSED) {
      try {
        await renderer.stop()
      } catch {
        // Ignore stop failures on already-stopped renderer.
      }
    }
  } catch {
    // Audio feedback is best-effort and must never surface as an RF write error.
  } finally {
    if (timeoutId !== -1) {
      clearTimeout(timeoutId)
    }
    if (renderer) {
      if (writeCallback) {
        try {
          renderer.off('writeData', writeCallback)
        } catch {
          // Ignore detach failures on already released renderer.
        }
      }
      try {
        await renderer.release()
      } catch {
        // Ignore release errors when the audio server already reclaimed the stream.
      }
    }
    confirmationPlaying = false
  }
}
