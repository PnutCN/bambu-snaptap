// SPDX-License-Identifier: GPL-3.0-or-later
import type { RgbColor } from '../domain/ColorMath'
import { sampleCenterSwatchRgb } from '../domain/ColorMath'
import { textRecognition } from '@kit.CoreVisionKit'
import { image } from '@kit.ImageKit'
import { camera } from '@kit.CameraKit'
import { hilog } from '@kit.PerformanceAnalysisKit'
import { common } from '@kit.AbilityKit'

export enum OcrStatus { Text, Empty, Unsupported }

export interface OcrResult {
  status: OcrStatus
  text: string
}

export class CoreVisionOcrService {
  private initialized: boolean = false

  async init(): Promise<boolean> {
    if (!this.initialized) {
      try {
        this.initialized = canIUse('SystemCapability.AI.OCR.TextRecognition') && await textRecognition.init()
      } catch {
        hilog.warn(0, 'SpoolVision', 'Offline OCR is unavailable')
      }
    }
    return this.initialized
  }

  // The caller owns the PixelMap. Never persist or log frames, recognized text or identifiers.
  async recognizeFromPixelMap(pixelMap: image.PixelMap): Promise<OcrResult> {
    if (await this.init()) {
      try {
        const result = await textRecognition.recognizeText({ pixelMap: pixelMap })
        const label = result.value.trim()
        return { status: label.length > 0 ? OcrStatus.Text : OcrStatus.Empty, text: label }
      } catch {
        hilog.warn(0, 'SpoolVision', 'OCR failed, using color only')
      }
    }
    return { status: OcrStatus.Unsupported, text: '' }
  }

  async release(): Promise<void> {
    if (this.initialized) {
      this.initialized = false
      try {
        await textRecognition.release()
      } catch {
        hilog.warn(0, 'SpoolVision', 'OCR release failed')
      }
    }
  }
}

export class CameraPreview {
  private input?: camera.CameraInput
  private preview?: camera.PreviewOutput
  private session?: camera.PhotoSession
  private surface: string = ''
  private size: image.Size = { width: 0, height: 0 }

  async start(context: common.UIAbilityContext, surface: string): Promise<boolean> {
    try {
      const manager = camera.getCameraManager(context)
      const devices = manager.getSupportedCameras()
      const device = devices.find((c: camera.CameraDevice) =>
        c.cameraPosition === camera.CameraPosition.CAMERA_POSITION_BACK) ?? devices[0]
      if (!device || !surface) {
        return false
      }
      const mode = camera.SceneMode.NORMAL_PHOTO
      const profiles = manager.getSupportedOutputCapability(device, mode).previewProfiles
      const profile = profiles.find((p: camera.Profile) => p.size.width === 1280 && p.size.height === 720)
        ?? profiles.find((p: camera.Profile) => p.size.width >= 640 && p.size.width <= 1920) ?? profiles[0]
      if (!profile) {
        return false
      }
      this.surface = surface
      this.size = { width: profile.size.width, height: profile.size.height }
      this.input = manager.createCameraInput(device)
      await this.input.open()
      this.preview = manager.createPreviewOutput(profile, surface)
      this.session = manager.createSession<camera.PhotoSession>(mode)
      this.session.beginConfig()
      this.session.addInput(this.input)
      this.session.addOutput(this.preview)
      await this.session.commitConfig()
      await this.session.start()
      return true
    } catch {
      hilog.warn(0, 'SpoolVision', 'Camera preview unavailable')
      await this.release()
      return false
    }
  }

  async frame(): Promise<image.PixelMap> {
    const map = await image.createPixelMapFromSurface(this.surface, { x: 0, y: 0, size: this.size })
    try {
      const info = await map.getImageInfo()
      if (info.pixelFormat === image.PixelMapFormat.BGRA_8888) {
        // API 12 convertPixelFormat handles YUV↔RGB only. Repack BGRA surfaces
        // explicitly with a tight stride, excluding any row padding.
        const stride = info.size.width * 4
        const pixels = new ArrayBuffer(stride * info.size.height)
        await map.readPixels({
          pixels: pixels, offset: 0, stride: stride, region: { x: 0, y: 0, size: info.size }
        })
        const rgba = await image.createPixelMap(pixels, {
          size: info.size, srcPixelFormat: info.pixelFormat, pixelFormat: image.PixelMapFormat.RGBA_8888
        })
        await map.release()
        return rgba
      }
      if (info.pixelFormat !== image.PixelMapFormat.RGBA_8888) {
        await map.convertPixelFormat(image.PixelMapFormat.RGBA_8888)
      }
      return map
    } catch {
      await map.release()
      throw new Error('Frame conversion failed')
    }
  }

  async release(): Promise<void> {
    // A disconnected device may reject stop. Still close every acquired handle.
    try { await this.session?.stop() } catch { hilog.warn(0, 'SpoolVision', 'Session stopped early') }
    try { await this.preview?.release() } catch { hilog.warn(0, 'SpoolVision', 'Preview release failed') }
    try { await this.session?.release() } catch { hilog.warn(0, 'SpoolVision', 'Session release failed') }
    try { await this.input?.close() } catch { hilog.warn(0, 'SpoolVision', 'Camera close failed') }
    this.session = undefined
    this.preview = undefined
    this.input = undefined
    this.surface = ''
  }

  hasFlash(): boolean {
    try {
      return this.session ? this.session.hasFlash() : false
    } catch {
      return false
    }
  }

  setTorch(enabled: boolean): boolean {
    try {
      if (!this.session || !this.session.hasFlash()) {
        return false
      }
      this.session.setFlashMode(enabled ? camera.FlashMode.FLASH_MODE_ALWAYS_OPEN : camera.FlashMode.FLASH_MODE_CLOSE)
      return true
    } catch {
      return false
    }
  }

  focusCenter(): void {
    try {
      this.session?.setFocusPoint({ x: 0.5, y: 0.5 })
    } catch {
      // Ignore on virtual or fixed-focus cameras.
    }
  }

  previewSize(): image.Size {
    return { width: this.size.width, height: this.size.height }
  }
}

export async function centerRgb(map: image.PixelMap): Promise<RgbColor> {
  const size = (await map.getImageInfo()).size
  const side = Math.min(48, size.width, size.height)
  const pixels = new Uint8Array(side * side * 4)
  await map.readPixels({
    pixels: pixels.buffer, offset: 0, stride: side * 4,
    region: {
      x: Math.floor((size.width - side) / 2), y: Math.floor((size.height - side) / 2),
      size: { width: side, height: side }
    }
  })
  const sample = sampleCenterSwatchRgb(pixels, side, side)
  if (!sample) throw new Error('No visible swatch pixels')
  return sample
}
