// SPDX-License-Identifier: GPL-3.0-or-later
import { audio } from '@kit.AudioKit'
import { deviceInfo } from '@kit.BasicServicesKit'

export function sliderHapticsAvailable(): boolean {
  return deviceInfo.sdkApiVersion >= 18
}

// Use native slider feedback where available without adding a vibration permission.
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
        // Gracefully ignore when device firmware restricts slider haptics without VIBRATE.
      }
    }
  }
}

// A short, gently tapered local confirmation tone using modern callback-driven AudioRenderer
// (on('writeData') + AudioDataCallbackResult, zero deprecated AudioRenderer.write usage).
// Audio errors never change the RF outcome.
export async function playConfirmation(): Promise<void> {
  if (!canIUse('SystemCapability.Multimedia.Audio.Renderer')) {
    return
  }
  const renderer = await audio.createAudioRenderer({
    streamInfo: {
      samplingRate: audio.AudioSamplingRate.SAMPLE_RATE_48000,
      channels: audio.AudioChannel.CHANNEL_1,
      sampleFormat: audio.AudioSampleFormat.SAMPLE_FORMAT_S16LE,
      encodingType: audio.AudioEncodingType.ENCODING_TYPE_RAW
    },
    rendererInfo: {
      usage: audio.StreamUsage.STREAM_USAGE_NOTIFICATION,
      rendererFlags: 0
    }
  })

  const tone = new Int16Array(4800)
  for (let i = 0; i < tone.length; i++) {
    tone[i] = Math.round(3600 * Math.sin(i * Math.PI / tone.length) * Math.sin(2 * Math.PI * 880 * i / 48000))
  }
  const pcmBytes = new Uint8Array(tone.buffer)
  let offset = 0
  let resolveDone: (() => void) | undefined
  const donePromise = new Promise<void>((resolve: () => void) => {
    resolveDone = resolve
  })

  const writeCallback = (buffer: ArrayBuffer): audio.AudioDataCallbackResult => {
    if (offset >= pcmBytes.byteLength) {
      resolveDone?.()
      resolveDone = undefined
      return audio.AudioDataCallbackResult.INVALID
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
      resolveDone?.()
      resolveDone = undefined
    }
    return audio.AudioDataCallbackResult.VALID
  }

  let timeoutId: number = -1
  try {
    renderer.on('writeData', writeCallback)
    await renderer.start()
    const timeoutPromise = new Promise<void>((resolve: () => void) => {
      timeoutId = setTimeout(() => resolve(), 600)
    })
    await Promise.race([donePromise, timeoutPromise])
    await renderer.drain()
    await renderer.stop()
  } finally {
    if (timeoutId !== -1) {
      clearTimeout(timeoutId)
    }
    try {
      renderer.off('writeData', writeCallback)
    } catch {
      // Ignore detach failures on already released renderer.
    }
    await renderer.release()
  }
}
