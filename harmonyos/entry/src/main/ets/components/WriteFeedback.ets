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
    if (deviceInfo.sdkApiVersion >= 18) instance.enableHapticFeedback(this.enabled)
  }
}

// A short, gently tapered local confirmation tone. Audio errors never change the RF outcome.
export async function playConfirmation(): Promise<void> {
  const renderer = await audio.createAudioRenderer({
    streamInfo: {
      samplingRate: audio.AudioSamplingRate.SAMPLE_RATE_48000, channels: audio.AudioChannel.CHANNEL_1,
      sampleFormat: audio.AudioSampleFormat.SAMPLE_FORMAT_S16LE, encodingType: audio.AudioEncodingType.ENCODING_TYPE_RAW
    },
    rendererInfo: { usage: audio.StreamUsage.STREAM_USAGE_NOTIFICATION, rendererFlags: 0 }
  })
  try {
    const tone = new Int16Array(4800)
    for (let i = 0; i < tone.length; i++) {
      tone[i] = Math.round(3600 * Math.sin(i * Math.PI / tone.length) * Math.sin(2 * Math.PI * 880 * i / 48000))
    }
    await renderer.start()
    let offset = 0
    while (offset < tone.byteLength) {
      const n = await renderer.write(tone.buffer.slice(offset))
      if (n <= 0) break
      offset += n
    }
    await renderer.drain()
  } finally {
    await renderer.release()
  }
}
