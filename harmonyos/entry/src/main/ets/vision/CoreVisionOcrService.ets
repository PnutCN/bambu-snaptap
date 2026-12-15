// SPDX-License-Identifier: GPL-3.0-or-later
import type { RgbColor } from '../domain/ColorMath'
import { sampleCenterSwatchRgb } from '../domain/ColorMath'
import { textRecognition } from '@kit.CoreVisionKit'
import { image } from '@kit.ImageKit'
import { camera } from '@kit.CameraKit'
import { display } from '@kit.ArkUI'
import { deviceInfo } from '@kit.BasicServicesKit'
import type { BusinessError } from '@kit.BasicServicesKit'
import { hilog } from '@kit.PerformanceAnalysisKit'
import { common } from '@kit.AbilityKit'

const VISION_DOMAIN: number = 0x0001
const VISION_TAG: string = 'SpoolVision'

export enum OcrStatus { Text, Empty, Unsupported }

export interface OcrResult {
  status: OcrStatus
  text: string
}

export class CoreVisionOcrService {
  private initialized: boolean = false
  private unsupported: boolean = false

  async init(): Promise<boolean> {
    if (this.unsupported) {
      return false
    }
    if (!this.initialized) {
      try {
        if (!canIUse('SystemCapability.AI.OCR.TextRecognition')) {
          this.unsupported = true
          return false
        }
        const ok = await textRecognition.init()
        this.initialized = ok
        if (!ok) {
          this.unsupported = true
          hilog.warn(VISION_DOMAIN, VISION_TAG, 'Offline OCR init returned false (unsupported on current runtime/emulator)')
        }
      } catch (err) {
        this.unsupported = true
        const code = (err as BusinessError)?.code ?? -1
        hilog.warn(VISION_DOMAIN, VISION_TAG, 'Offline OCR unavailable, code=%{public}d', code)
      }
    }
    return this.initialized
  }

  // The caller owns the PixelMap. Never persist or log frames, recognized text or identifiers.
  async recognizeFromPixelMap(pixelMap: image.PixelMap): Promise<OcrResult> {
    if (await this.init()) {
      try {
        const result = await textRecognition.recognizeText(
          { pixelMap: pixelMap },
          { isDirectionDetectionSupported: true }
        )
        const label = result.value.trim()
        return { status: label.length > 0 ? OcrStatus.Text : OcrStatus.Empty, text: label }
      } catch (err) {
        const code = (err as BusinessError)?.code ?? -1
        hilog.warn(VISION_DOMAIN, VISION_TAG, 'OCR recognize failed, code=%{public}d', code)
        // Error 1009900001/1009900002 or capability unsupported: avoid retrying forever on emulator.
        if (code === 801 || code === 1009900001 || code === 1009900002) {
          this.unsupported = true
          return { status: OcrStatus.Unsupported, text: '' }
        }
        return { status: OcrStatus.Empty, text: '' }
      }
    }
    return { status: OcrStatus.Unsupported, text: '' }
  }

  async release(): Promise<void> {
    this.unsupported = false
    if (this.initialized) {
      this.initialized = false
      try {
        await textRecognition.release()
      } catch {
        hilog.warn(VISION_DOMAIN, VISION_TAG, 'OCR release failed')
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
  private sensorOrientation: number = 90
  private activePreviewRotation: number = 90

  private displayRotationDegrees(): number {
    try {
      if (typeof display.getDefaultDisplaySync === 'function') {
        const rot = Number(display.getDefaultDisplaySync().rotation)
        return Number.isFinite(rot) ? (((rot % 4) + 4) % 4) * 90 : 0
      }
    } catch {
      // Fallback to portrait 0 deg if display metadata is unavailable.
    }
    return 0
  }

  async start(context: common.UIAbilityContext, surface: string): Promise<boolean> {
    await this.release()
    try {
      const manager = camera.getCameraManager(context)
      const devices = manager.getSupportedCameras()
      const device = devices.find((c: camera.CameraDevice) =>
        c.cameraPosition === camera.CameraPosition.CAMERA_POSITION_BACK) ?? devices[0]
      if (!device || !surface) {
        return false
      }
      this.sensorOrientation = typeof device.cameraOrientation === 'number' ? device.cameraOrientation : 90
      const mode = camera.SceneMode.NORMAL_PHOTO
      const allProfiles = manager.getSupportedOutputCapability(device, mode).previewProfiles
      const yuvProfiles = allProfiles.filter((p: camera.Profile) =>
        p.format === camera.CameraFormat.CAMERA_FORMAT_YUV_420_SP)
      const profiles = yuvProfiles.length > 0 ? yuvProfiles : allProfiles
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
      this.syncPreviewRotation()
      try {
        if (this.session.isFocusModeSupported(camera.FocusMode.FOCUS_MODE_CONTINUOUS_AUTO)) {
          this.session.setFocusMode(camera.FocusMode.FOCUS_MODE_CONTINUOUS_AUTO)
        }
      } catch {
        // Ignore on virtual or fixed-focus cameras.
      }
      await this.session.start()
      return true
    } catch (err) {
      const code = (err as BusinessError)?.code ?? -1
      hilog.warn(VISION_DOMAIN, VISION_TAG, 'Camera preview unavailable, code=%{public}d', code)
      await this.release()
      return false
    }
  }

  syncPreviewRotation(): number {
    const displayDeg = this.displayRotationDegrees()
    let rot = ((this.sensorOrientation - displayDeg) % 360 + 360) % 360
    try {
      if (this.preview && typeof this.preview.getPreviewRotation === 'function') {
        rot = Number(this.preview.getPreviewRotation(displayDeg))
        if (typeof this.preview.setPreviewRotation === 'function') {
          this.preview.setPreviewRotation(rot as camera.ImageRotation, false)
        }
      }
    } catch {
      // Keep computed fallback rotation when camera driver rejects explicit rotation update.
    }
    this.activePreviewRotation = rot
    return rot
  }

  private async captureSurfacePixelMap(): Promise<image.PixelMap> {
    let usedTransformCapture = false
    let map: image.PixelMap | undefined = undefined

    if (deviceInfo.sdkApiVersion >= 23) {
      try {
        map = await image.createPixelMapFromSurfaceWithTransformation(this.surface, true)
        usedTransformCapture = true
      } catch {
        map = undefined
      }
    }
    if (!map && deviceInfo.sdkApiVersion >= 15) {
      try {
        map = await image.createPixelMapFromSurface(this.surface)
      } catch {
        map = undefined
      }
    }
    if (!map) {
      try {
        map = await image.createPixelMapFromSurface(this.surface, { x: 0, y: 0, size: this.size })
      } catch (error) {
        throw new Error('Camera frame unavailable')
      }
    }

    // If raw sensor buffer was captured without surface transform (API 12-22),
    // apply the live preview rotation relative to current display orientation so OCR reads upright labels.
    const rot = this.previewRotation()
    if (!usedTransformCapture && rot !== 0) {
      try {
        map.rotateSync(rot)
      } catch {
        // Continue with unrotated frame; CoreVisionKit direction detection remains enabled.
      }
    }
    return map
  }

  async frame(): Promise<image.PixelMap> {
    const map = await this.captureSurfacePixelMap()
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
    } catch (err) {
      await map.release()
      const code = (err as BusinessError)?.code ?? -1
      hilog.warn(VISION_DOMAIN, VISION_TAG, 'Frame conversion failed, code=%{public}d', code)
      throw new Error('Frame conversion failed')
    }
  }

  async release(): Promise<void> {
    // A disconnected device may reject stop. Still close every acquired handle.
    try { await this.session?.stop() } catch { hilog.warn(VISION_DOMAIN, VISION_TAG, 'Session stopped early') }
    try { await this.preview?.release() } catch { hilog.warn(VISION_DOMAIN, VISION_TAG, 'Preview release failed') }
    try { await this.session?.release() } catch { hilog.warn(VISION_DOMAIN, VISION_TAG, 'Session release failed') }
    try { await this.input?.close() } catch { hilog.warn(VISION_DOMAIN, VISION_TAG, 'Camera close failed') }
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

  previewRotation(): number {
    const displayDeg = this.displayRotationDegrees()
    try {
      if (this.preview && typeof this.preview.getPreviewRotation === 'function') {
        const rot = Number(this.preview.getPreviewRotation(displayDeg))
        this.activePreviewRotation = rot
        return rot
      }
    } catch {
      // Fall back to last synced rotation or sensor orientation.
    }
    return this.activePreviewRotation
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
  // Sample the full inscribed circle of the cropped center swatch instead of 4% of 48px.
  const sample = sampleCenterSwatchRgb(pixels, side, side, Math.max(4, Math.floor(side / 2)))
  if (!sample) throw new Error('No visible swatch pixels')
  return sample
}
