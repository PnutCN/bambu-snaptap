// SPDX-License-Identifier: GPL-3.0-or-later
import type { RgbColor } from '../domain/ColorMath'
import { rgbToLab, sampleCenterSwatchRgb, profileCost, visibleCrop, unpackBgra } from '../domain/ColorMath'
import type { FilamentVariant, LabColor } from '../domain/CatalogModels'
import type { MatchCandidate, SnapQuery } from '../domain/FilamentMatcher'
import { FrameClock, LiveMatches } from '../domain/LiveMatches'
import { OcrSignals, StickyOcrAccumulator } from '../domain/OcrNormalizer'
import type { StickyToken } from '../domain/OcrNormalizer'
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
const OCR_ERR_CAPABILITY_UNSUPPORTED: number = 801
const OCR_ERR_TRANSIENT: number = 1001400001
const OCR_ERR_SERVICE_ABNORMAL: number = 1001400002
const MAX_TRANSIENT_OCR_FAILURES: number = 5
const DEFAULT_CROSSHAIR_HALF_EXTENT: number = 0.06
const HIGH_GLARE_THRESHOLD: number = 0.15
const TEXT_OVERLAP_HOLD_MS: number = 850
const PIXEL_FORMAT_NV21: number = 8
const PIXEL_FORMAT_NV12: number = 9
const PIXEL_FORMAT_YCBCR_P010: number = 11
const PIXEL_FORMAT_YCRCB_P010: number = 12
const PIXEL_FORMAT_Y8: number = 14

function isYuvPixelFormat(fmt: image.PixelMapFormat | undefined): boolean {
  if (fmt === undefined) return false
  const code = Number(fmt)
  return code === PIXEL_FORMAT_NV21 || code === PIXEL_FORMAT_NV12 ||
    code === PIXEL_FORMAT_YCBCR_P010 || code === PIXEL_FORMAT_YCRCB_P010 ||
    code === PIXEL_FORMAT_Y8
}

export enum OcrStatus { Text, Empty, Unsupported }

export type SnapShutterNoticeKind = 'none' | 'previous_frame' | 'retry'

export interface OcrResult {
  status: OcrStatus
  text: string
  crosshairOverlapsText: boolean
  transientError?: boolean
}

export interface SnapFrozenPayload {
  candidates: MatchCandidate[]
  status: OcrStatus
  primaryHex: string
  secondaryHex: string
  primaryLab?: LabColor
  secondaryLab?: LabColor
  highGlareRatio?: boolean
  crosshairOverlapsText?: boolean
  ocrText: string
  ocrSignals?: OcrSignals
  ocrOnly: boolean
  pills: string[]
  fromPreviousFrame?: boolean
}

export interface CenterSwatchSample {
  rgb: RgbColor
  glareRatio: number
  highGlareRatio: boolean
}

function pointsOverlapCenter(
  points: Array<textRecognition.PixelPoint> | undefined,
  width: number,
  height: number,
  halfExtent: number
): boolean {
  if (!points || points.length === 0) return false
  let minX = Infinity
  let minY = Infinity
  let maxX = -Infinity
  let maxY = -Infinity
  let validCount = 0
  for (const pt of points) {
    if (Number.isFinite(pt.x) && Number.isFinite(pt.y)) {
      if (pt.x < minX) minX = pt.x
      if (pt.x > maxX) maxX = pt.x
      if (pt.y < minY) minY = pt.y
      if (pt.y > maxY) maxY = pt.y
      validCount++
    }
  }
  if (validCount === 0 || maxX <= minX || maxY <= minY) return false
  const left = Math.max(0, Math.min(1, minX / width))
  const right = Math.max(0, Math.min(1, maxX / width))
  const top = Math.max(0, Math.min(1, minY / height))
  const bottom = Math.max(0, Math.min(1, maxY / height))
  if (right <= left || bottom <= top) return false
  const cMin = 0.5 - halfExtent
  const cMax = 0.5 + halfExtent
  return right >= cMin && left <= cMax && bottom >= cMin && top <= cMax
}

export function ocrOverlapsCenterReticle(
  blocks: Array<textRecognition.TextBlock> | undefined,
  width: number,
  height: number,
  halfExtent: number = DEFAULT_CROSSHAIR_HALF_EXTENT
): boolean {
  if (!blocks || blocks.length === 0 || !(width > 0 && height > 0)) return false
  for (const block of blocks) {
    const lines: Array<textRecognition.TextLine> | undefined = block.lines
    if (!lines) continue
    for (const line of lines) {
      const linePoints: Array<textRecognition.PixelPoint> | undefined = line.cornerPoints
      if (linePoints && linePoints.length > 0) {
        if (pointsOverlapCenter(linePoints, width, height, halfExtent)) return true
      } else {
        const words: Array<textRecognition.TextWord> | undefined = line.words
        if (!words) continue
        for (const word of words) {
          if (pointsOverlapCenter(word.cornerPoints, width, height, halfExtent)) return true
        }
      }
    }
  }
  return false
}

export class CoreVisionOcrService {
  private initialized: boolean = false
  private unsupported: boolean = false
  private transientFailures: number = 0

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
        if (ok) {
          this.transientFailures = 0
        } else {
          this.unsupported = true
          hilog.warn(VISION_DOMAIN, VISION_TAG, 'Offline OCR init returned false (unsupported on current runtime/emulator)')
        }
      } catch (err) {
        const code = (err as BusinessError)?.code ?? -1
        if (code === OCR_ERR_TRANSIENT) {
          this.transientFailures++
          if (this.transientFailures >= MAX_TRANSIENT_OCR_FAILURES) {
            this.unsupported = true
          }
        } else {
          this.unsupported = true
        }
        hilog.warn(VISION_DOMAIN, VISION_TAG, 'Offline OCR unavailable, code=%{public}d', code)
      }
    }
    return this.initialized
  }

  // The caller owns the PixelMap. Never persist or log frames, recognized text or identifiers.
  async recognizeFromPixelMap(pixelMap: image.PixelMap): Promise<OcrResult> {
    if (await this.init()) {
      try {
        let width = 0
        let height = 0
        try {
          const info = await pixelMap.getImageInfo()
          width = info.size.width
          height = info.size.height
        } catch {
          // Proceed with OCR even if pixelMap dimensions are unavailable.
        }
        const result = await textRecognition.recognizeText(
          { pixelMap: pixelMap },
          { isDirectionDetectionSupported: true }
        )
        this.transientFailures = 0
        const rawValue: string | undefined = result.value
        const label = (rawValue ?? '').trim()
        const blocks: Array<textRecognition.TextBlock> | undefined = result.blocks
        const overlaps = label.length > 0 && ocrOverlapsCenterReticle(blocks, width, height)
        return {
          status: label.length > 0 ? OcrStatus.Text : OcrStatus.Empty,
          text: label,
          crosshairOverlapsText: overlaps
        }
      } catch (err) {
        const code = (err as BusinessError)?.code ?? -1
        hilog.warn(VISION_DOMAIN, VISION_TAG, 'OCR recognize failed, code=%{public}d', code)
        if (code === OCR_ERR_CAPABILITY_UNSUPPORTED || code === OCR_ERR_SERVICE_ABNORMAL) {
          this.unsupported = true
          return { status: OcrStatus.Unsupported, text: '', crosshairOverlapsText: false }
        }
        if (code === OCR_ERR_TRANSIENT) {
          this.transientFailures++
          if (this.transientFailures >= MAX_TRANSIENT_OCR_FAILURES) {
            this.unsupported = true
            return { status: OcrStatus.Unsupported, text: '', crosshairOverlapsText: false }
          }
          return { status: OcrStatus.Empty, text: '', crosshairOverlapsText: false, transientError: true }
        }
        return { status: OcrStatus.Empty, text: '', crosshairOverlapsText: false, transientError: true }
      }
    }
    return {
      status: this.unsupported ? OcrStatus.Unsupported : OcrStatus.Empty,
      text: '',
      crosshairOverlapsText: false,
      transientError: !this.unsupported
    }
  }

  async release(): Promise<void> {
    this.unsupported = false
    this.transientFailures = 0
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
  private activePreviewRotation: number = 0
  private committedDisplay: number = -1
  private committedDisplayId: number = -1
  private lens: string = ''
  private legacySize?: image.Size
  mirrored: boolean = false

  private preferred(devices: camera.CameraDevice[]): camera.CameraDevice | undefined {
    return devices.find((c: camera.CameraDevice) =>
      c.cameraPosition === camera.CameraPosition.CAMERA_POSITION_BACK) ?? devices[0]
  }

  lensChanged(context: common.UIAbilityContext): boolean {
    try {
      return this.preferred(camera.getCameraManager(context).getSupportedCameras())?.cameraId !== this.lens
    } catch {
      return true
    }
  }

  private displayRotationDegrees(displayId?: number): number {
    try {
      if (displayId !== undefined && Number.isInteger(displayId) && displayId >= 0 &&
        typeof display.getDisplayByIdSync === 'function') {
        const rot = Number(display.getDisplayByIdSync(displayId).rotation)
        if (Number.isFinite(rot)) {
          return (((rot % 4) + 4) % 4) * 90
        }
      }
    } catch {
      // Fall back to default display when active window displayId is unavailable.
    }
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

  invalidatePreviewRotation(): void {
    this.committedDisplay = -1
    this.committedDisplayId = -1
  }

  async start(
    context: common.UIAbilityContext,
    surface: string,
    w: number,
    h: number,
    displayId?: number
  ): Promise<boolean> {
    await this.release()
    try {
      const manager = camera.getCameraManager(context)
      const devices = manager.getSupportedCameras()
      const device = this.preferred(devices)
      if (!device || !surface) return false
      this.lens = device.cameraId
      this.mirrored = device.cameraPosition === camera.CameraPosition.CAMERA_POSITION_FRONT
      const mode = camera.SceneMode.NORMAL_PHOTO
      const allProfiles = manager.getSupportedOutputCapability(device, mode).previewProfiles
      const yuvProfiles = allProfiles.filter((p: camera.Profile) =>
        p.format === camera.CameraFormat.CAMERA_FORMAT_YUV_420_SP)
      const profiles = yuvProfiles.length > 0 ? yuvProfiles : allProfiles
      const profile = profiles.slice().sort((a: camera.Profile, b: camera.Profile) =>
        profileCost({ width: a.size.width, height: a.size.height }, w, h) -
        profileCost({ width: b.size.width, height: b.size.height }, w, h))[0]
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
      if (!this.syncPreviewRotation(displayId, true)) throw new Error('Preview orientation unavailable')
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

  syncPreviewRotation(displayId?: number, force: boolean = false): boolean {
    const resolvedId = displayId !== undefined && Number.isInteger(displayId) && displayId >= 0 ? displayId : -1
    const displayDeg = this.displayRotationDegrees(resolvedId >= 0 ? resolvedId : undefined)
    if (!force && this.committedDisplay === displayDeg && this.committedDisplayId === resolvedId) return true
    if (!this.preview) return false
    try {
      const angle = this.preview.getPreviewRotation(displayDeg)
      this.preview.setPreviewRotation(angle, false)
      this.activePreviewRotation = Number(angle)
      this.committedDisplay = displayDeg
      this.committedDisplayId = resolvedId
      this.legacySize = undefined
      return true
    } catch {
      // Preserve the last committed geometry. Sampling stays suspended until a successful sync.
      return false
    }
  }

  private orientedSize(): image.Size {
    return this.activePreviewRotation % 180 === 0 ? this.size :
      { width: this.size.height, height: this.size.width }
  }

  private async safeRelease(map: image.PixelMap | undefined): Promise<void> {
    if (!map) return
    try {
      await map.release()
    } catch {
      hilog.warn(VISION_DOMAIN, VISION_TAG, 'PixelMap release failed')
    }
  }

  private async copyToMutableRgba(source: image.PixelMap, info: image.ImageInfo): Promise<image.PixelMap> {
    const size: image.Size = { width: info.size.width, height: info.size.height }
    const fmt: image.PixelMapFormat | undefined = info.pixelFormat
    if (isYuvPixelFormat(fmt)) {
      const yuvFmt = fmt as image.PixelMapFormat
      const byteCount = source.getPixelBytesNumber()
      if (!(byteCount > 0)) {
        throw new Error('YUV conversion failed')
      }
      const buf = new ArrayBuffer(byteCount)
      await source.readPixelsToBuffer(buf)
      try {
        return await image.createPixelMap(buf, {
          size: size,
          editable: true,
          srcPixelFormat: yuvFmt,
          pixelFormat: image.PixelMapFormat.RGBA_8888
        })
      } catch {
        const mutable = await image.createPixelMap(buf, {
          size: size,
          editable: true,
          srcPixelFormat: yuvFmt,
          pixelFormat: yuvFmt
        })
        try {
          await mutable.convertPixelFormat(image.PixelMapFormat.RGBA_8888)
          return mutable
        } catch {
          await this.safeRelease(mutable)
          throw new Error('YUV conversion failed')
        }
      }
    }
    if (fmt === undefined || fmt === image.PixelMapFormat.RGBA_8888 || fmt === image.PixelMapFormat.BGRA_8888) {
      // Per ImageKit PixelMap.readPixels spec, area readPixels always outputs BGRA_8888 for non-YUV PixelMaps.
      const stride = size.width * 4
      const pixels = new ArrayBuffer(stride * size.height)
      await source.readPixels({
        pixels: pixels, offset: 0, stride: stride,
        region: { x: 0, y: 0, size: size }
      })
      return await image.createPixelMap(pixels, {
        size: size,
        editable: true,
        srcPixelFormat: image.PixelMapFormat.BGRA_8888,
        pixelFormat: image.PixelMapFormat.RGBA_8888
      })
    }
    try {
      const byteCount = source.getPixelBytesNumber()
      if (byteCount > 0) {
        const buf = new ArrayBuffer(byteCount)
        await source.readPixelsToBuffer(buf)
        try {
          return await image.createPixelMap(buf, {
            size: size,
            editable: true,
            srcPixelFormat: fmt,
            pixelFormat: image.PixelMapFormat.RGBA_8888
          })
        } catch {
          const mutable = await image.createPixelMap(buf, {
            size: size,
            editable: true,
            srcPixelFormat: fmt,
            pixelFormat: fmt
          })
          try {
            await mutable.convertPixelFormat(image.PixelMapFormat.RGBA_8888)
            return mutable
          } catch {
            await this.safeRelease(mutable)
            throw new Error('PixelMap conversion failed')
          }
        }
      }
    } catch {
      // Non-YUV fallback via area readPixels, which outputs BGRA_8888 per ImageKit spec.
    }
    const stride = size.width * 4
    const pixels = new ArrayBuffer(stride * size.height)
    await source.readPixels({
      pixels: pixels, offset: 0, stride: stride,
      region: { x: 0, y: 0, size: size }
    })
    return await image.createPixelMap(pixels, {
      size: size,
      editable: true,
      srcPixelFormat: image.PixelMapFormat.BGRA_8888,
      pixelFormat: image.PixelMapFormat.RGBA_8888
    })
  }

  private async legacyFrame(): Promise<image.PixelMap> {
    // An exact rectangle in the wrong orientation exceeds one buffer axis. Never request
    // the intersection (a top-left crop). Reject drivers that silently clip the request.
    const sizes: image.Size[] = this.legacySize ? [this.legacySize] : [this.orientedSize(), this.size]
    for (const size of sizes) {
      let map: image.PixelMap | undefined = undefined
      try {
        map = await image.createPixelMapFromSurface(this.surface, { x: 0, y: 0, size: size })
        const actual = (await map.getImageInfo()).size
        if (actual.width === size.width && actual.height === size.height) {
          this.legacySize = size
          return map
        }
      } catch {
        // Try the other full-frame orientation.
      }
      await this.safeRelease(map)
    }
    this.legacySize = undefined
    throw new Error('Full camera frame unavailable')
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
    if (!map) map = await this.legacyFrame()
    try {
      const info = await map.getImageInfo()
      const raw = info.size
      if (!usedTransformCapture && this.activePreviewRotation !== 0 &&
        raw.width === this.size.width && raw.height === this.size.height) {
        if (map.isEditable === false) {
          const mutable = await this.copyToMutableRgba(map, info)
          try {
            mutable.rotateSync(this.activePreviewRotation)
          } catch {
            await this.safeRelease(mutable)
            throw new Error('Invalid preview orientation')
          }
          await this.safeRelease(map)
          return mutable
        }
        try {
          map.rotateSync(this.activePreviewRotation)
        } catch {
          const mutable = await this.copyToMutableRgba(map, info)
          try {
            mutable.rotateSync(this.activePreviewRotation)
          } catch {
            await this.safeRelease(mutable)
            throw new Error('Invalid preview orientation')
          }
          await this.safeRelease(map)
          return mutable
        }
      }
      return map
    } catch {
      await this.safeRelease(map)
      throw new Error('Invalid preview orientation')
    }
  }

  async frame(w: number, h: number, ocr: boolean): Promise<image.PixelMap> {
    let map: image.PixelMap | undefined = await this.captureSurfacePixelMap()
    let rgba: image.PixelMap | undefined = undefined
    try {
      let info = await map.getImageInfo()
      let bgra = info.pixelFormat === image.PixelMapFormat.BGRA_8888
      if (!bgra && info.pixelFormat !== image.PixelMapFormat.RGBA_8888) {
        if (map.isEditable === false) {
          const converted = await this.copyToMutableRgba(map, info)
          await this.safeRelease(map)
          map = converted
          info = await map.getImageInfo()
          bgra = info.pixelFormat === image.PixelMapFormat.BGRA_8888
        } else {
          try {
            await map.convertPixelFormat(image.PixelMapFormat.RGBA_8888)
            info = await map.getImageInfo()
            bgra = info.pixelFormat === image.PixelMapFormat.BGRA_8888
          } catch {
            const converted = await this.copyToMutableRgba(map, info)
            await this.safeRelease(map)
            map = converted
            info = await map.getImageInfo()
            bgra = info.pixelFormat === image.PixelMapFormat.BGRA_8888
          }
        }
      }
      if (!ocr) {
        const out = map
        map = undefined
        return out
      }
      const full = info.size
      const oriented = this.orientedSize()
      const crop = visibleCrop({ width: full.width, height: full.height }, w, h,
        { width: oriented.width, height: oriented.height })
      if (!bgra && crop.size.width === full.width && crop.size.height === full.height) {
        const out = map
        map = undefined
        return out
      }
      // Surface maps can be immutable. Read only the visible rectangle into a tight OCR buffer.
      // Per ImageKit PixelMap.readPixels spec, area readPixels outputs BGRA_8888 regardless of source RGBA/BGRA format.
      const size: image.Size = { width: crop.size.width, height: crop.size.height }
      const stride = size.width * 4
      const pixels = new ArrayBuffer(stride * size.height)
      await map.readPixels({ pixels: pixels, offset: 0, stride: stride, region: { x: crop.x, y: crop.y, size: size } })
      rgba = await image.createPixelMap(pixels, {
        size: size,
        srcPixelFormat: image.PixelMapFormat.BGRA_8888,
        pixelFormat: image.PixelMapFormat.RGBA_8888
      })
      const source = map
      map = undefined
      await this.safeRelease(source)
      const out = rgba
      rgba = undefined
      return out
    } catch (err) {
      await this.safeRelease(rgba)
      await this.safeRelease(map)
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
    this.committedDisplay = -1
    this.committedDisplayId = -1
    this.lens = ''
    this.mirrored = false
    this.legacySize = undefined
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

  previewRotation(): number { return this.activePreviewRotation }
}

export function computeGlareRatio(
  rgbaBytes: Uint8Array,
  width: number,
  height: number,
  radiusOverride?: number
): number {
  if (!Number.isInteger(width) || !Number.isInteger(height) || width <= 0 || height <= 0 ||
    rgbaBytes.length !== width * height * 4) return 0
  const cx = (width - 1) / 2
  const cy = (height - 1) / 2
  const radius = radiusOverride !== undefined && radiusOverride > 0
    ? Math.max(1, Math.min(Math.round(radiusOverride), Math.floor(Math.min(width, height) / 2)))
    : Math.max(4, Math.round(Math.min(width, height) * 0.04))
  const step = Math.max(1, Math.floor(radius / 16))
  let total = 0
  let white = 0
  let glare = 0
  for (let y = Math.max(0, Math.ceil(cy - radius)); y <= Math.min(height - 1, cy + radius); y += step) {
    for (let x = Math.max(0, Math.ceil(cx - radius)); x <= Math.min(width - 1, cx + radius); x += step) {
      if ((x - cx) * (x - cx) + (y - cy) * (y - cy) > radius * radius) continue
      const offset = 4 * (y * width + x)
      if (rgbaBytes[offset + 3] === 0) continue
      const r = rgbaBytes[offset]
      const g = rgbaBytes[offset + 1]
      const b = rgbaBytes[offset + 2]
      const peak = Math.max(r, g, b)
      const minC = Math.min(r, g, b)
      const luma = 0.2126 * r + 0.7152 * g + 0.0722 * b
      if (peak > 0 && luma > 215 && (peak - minC) / peak < 0.12) white++
      if (peak >= 250) glare++
      total++
    }
  }
  if (total === 0) return 0
  const isGenuineWhite = (white / total) > 0.80
  return isGenuineWhite ? 0 : glare / total
}

export async function centerSwatch(map: image.PixelMap): Promise<CenterSwatchSample> {
  const info = await map.getImageInfo()
  if (isYuvPixelFormat(info.pixelFormat)) {
    throw new Error('YUV PixelMap must be converted before center swatch sampling')
  }
  const size = info.size
  const side = Math.min(48, size.width, size.height)
  const pixels = new Uint8Array(side * side * 4)
  await map.readPixels({
    pixels: pixels.buffer, offset: 0, stride: side * 4,
    region: {
      x: Math.floor((size.width - side) / 2), y: Math.floor((size.height - side) / 2),
      size: { width: side, height: side }
    }
  })
  // Per ImageKit PixelMap.readPixels spec, non-YUV area reads always return BGRA_8888 regardless of source pixelFormat.
  const rgba = unpackBgra(pixels, side, side, side * 4)
  const radius = Math.max(4, Math.floor(side / 2))
  const sample = sampleCenterSwatchRgb(rgba, side, side, radius)
  if (!sample) throw new Error('No visible swatch pixels')
  const glareRatio = computeGlareRatio(rgba, side, side, radius)
  return { rgb: sample, glareRatio: glareRatio, highGlareRatio: glareRatio > HIGH_GLARE_THRESHOLD }
}

export async function centerRgb(map: image.PixelMap): Promise<RgbColor> {
  return (await centerSwatch(map)).rgb
}

export interface SnapPipelineHost {
  now: () => number
  isZh: () => boolean
  catalog: () => FilamentVariant[]
  matchQuery: (query: SnapQuery) => MatchCandidate[]
  captureFrame: (ocr: boolean) => Promise<image.PixelMap>
  sampleSwatch: (frame: image.PixelMap) => Promise<CenterSwatchSample>
  recognizeOcr: (frame: image.PixelMap) => Promise<OcrResult>
  probeMatte?: (frame: image.PixelMap, isValid: () => boolean) => Promise<void>
  onStateSync: () => void
  onMatches: (payload: SnapFrozenPayload) => void
  onShutterNotice?: (kind: SnapShutterNoticeKind) => void
  onPreviewFailed: () => void
  onBestCandidate?: (bestId: string) => void
}

export class SnapFramePipeline {
  readonly clock: FrameClock = new FrameClock()
  readonly live: LiveMatches
  readonly ocrAcc: StickyOcrAccumulator = new StickyOcrAccumulator(6)
  rgb: number[] = []
  secondRgb: number[] = []
  ocrOnly: boolean = false
  ocrChecked: boolean = false
  ocrUnsupported: boolean = false
  ocrTokens: StickyToken[] = []
  highGlareRatio: boolean = false
  lastTextOverlapAtMs: number = 0
  shutterNotice: SnapShutterNoticeKind = 'none'
  busy: boolean = false
  warmUntil: number = 0
  failures: number = 0
  generation: number = 0
  private lastCoherentSnapshot?: SnapFrozenPayload
  private pending: Promise<void> = Promise.resolve()
  private readonly host: SnapPipelineHost

  constructor(host: SnapPipelineHost, live?: LiveMatches) {
    this.host = host
    this.live = live ?? new LiveMatches()
  }

  static rgbToHex(arr: number[]): string {
    if (arr.length < 3) return ''
    return '#' + arr.map((channel: number) => channel.toString(16).padStart(2, '0')).join('').toUpperCase()
  }

  enqueue(work: () => Promise<void>): Promise<void> {
    this.pending = this.pending.catch(() => {}).then(work)
    return this.pending
  }

  invalidate(): void {
    this.clock.invalidate()
    this.busy = false
    this.host.onStateSync()
  }

  invalidateSnapshot(): void {
    this.lastCoherentSnapshot = undefined
  }

  setShutterNotice(kind: SnapShutterNoticeKind): void {
    if (this.shutterNotice !== kind) {
      this.shutterNotice = kind
      this.host.onShutterNotice?.(kind)
    }
  }

  dismissShutterNotice(): void {
    this.setShutterNotice('none')
    this.host.onStateSync()
  }

  isTextOverlapActive(nowMs: number = this.host.now()): boolean {
    return this.lastTextOverlapAtMs > 0 && (nowMs - this.lastTextOverlapAtMs) <= TEXT_OVERLAP_HOLD_MS
  }

  private latchOcrText(rawText: string): void {
    const changed = this.ocrAcc.ingest(rawText, this.host.catalog())
    if (changed) {
      this.ocrTokens = this.ocrAcc.visibleTokens()
    }
  }

  runMatcher(nowMs: number = this.host.now()): MatchCandidate[] {
    const primaryLab = this.rgb.length === 3 ? rgbToLab(this.rgb[0], this.rgb[1], this.rgb[2]) : null
    const secondaryLab = this.secondRgb.length === 3
      ? rgbToLab(this.secondRgb[0], this.secondRgb[1], this.secondRgb[2])
      : null
    const signals = this.ocrAcc.hasActiveContent() ? this.ocrAcc.buildSignals() : undefined
    const text = this.ocrAcc.summaryText(this.host.isZh())
    return this.host.matchQuery({
      primaryLab: primaryLab,
      secondaryLab: secondaryLab,
      highGlareRatio: this.highGlareRatio,
      ocrSignals: signals,
      ocrText: signals ? undefined : text,
      ignoreColor: this.ocrOnly,
      crosshairOverlapsText: this.isTextOverlapActive(nowMs),
      topK: 6
    })
  }

  private buildSnapshot(candidates: MatchCandidate[], fromPreviousFrame: boolean, nowMs: number): SnapFrozenPayload {
    const zh = this.host.isZh()
    const tokens = this.ocrTokens.slice()
    return {
      candidates: candidates.slice(),
      status: this.ocrUnsupported ? OcrStatus.Unsupported : tokens.length ? OcrStatus.Text : OcrStatus.Empty,
      primaryHex: SnapFramePipeline.rgbToHex(this.rgb),
      secondaryHex: SnapFramePipeline.rgbToHex(this.secondRgb),
      primaryLab: this.rgb.length === 3 ? rgbToLab(this.rgb[0], this.rgb[1], this.rgb[2]) : undefined,
      secondaryLab: this.secondRgb.length === 3 ? rgbToLab(this.secondRgb[0], this.secondRgb[1], this.secondRgb[2]) : undefined,
      highGlareRatio: this.highGlareRatio,
      crosshairOverlapsText: this.isTextOverlapActive(nowMs),
      ocrText: this.ocrAcc.summaryText(zh),
      ocrSignals: this.ocrAcc.hasActiveContent() ? this.ocrAcc.buildSignals() : undefined,
      ocrOnly: this.ocrOnly,
      pills: tokens.map((t: StickyToken) => zh ? t.displayLabel : t.displayLabelEn),
      fromPreviousFrame: fromPreviousFrame
    }
  }

  private clonePayload(base: SnapFrozenPayload, fromPreviousFrame: boolean): SnapFrozenPayload {
    return {
      candidates: base.candidates.slice(),
      status: base.status,
      primaryHex: base.primaryHex,
      secondaryHex: base.secondaryHex,
      primaryLab: base.primaryLab ? { l: base.primaryLab.l, a: base.primaryLab.a, b: base.primaryLab.b } : undefined,
      secondaryLab: base.secondaryLab ? { l: base.secondaryLab.l, a: base.secondaryLab.a, b: base.secondaryLab.b } : undefined,
      highGlareRatio: base.highGlareRatio,
      crosshairOverlapsText: base.crosshairOverlapsText,
      ocrText: base.ocrText,
      ocrSignals: base.ocrSignals,
      ocrOnly: base.ocrOnly,
      pills: base.pills.slice(),
      fromPreviousFrame: fromPreviousFrame
    }
  }

  clearSignals(): void {
    this.secondRgb = []
    this.ocrAcc.reset()
    this.ocrTokens = []
    this.ocrOnly = false
    this.highGlareRatio = false
    this.lastTextOverlapAtMs = 0
    this.rgb = []
    this.lastCoherentSnapshot = undefined
    this.setShutterNotice('none')
    this.live.clear()
    this.host.onStateSync()
  }

  stop(): void {
    this.generation++
    this.busy = false
    this.clock.invalidate()
    this.clearSignals()
    this.ocrUnsupported = false
    this.ocrChecked = false
    this.failures = 0
    this.host.onStateSync()
  }

  rerank(): void {
    this.clock.invalidate()
    const nowMs = this.host.now()
    if (this.rgb.length === 3 || (this.ocrOnly && this.ocrAcc.hasActiveContent())) {
      const ranked = this.runMatcher(nowMs)
      this.lastCoherentSnapshot = ranked.length > 0 ? this.buildSnapshot(ranked, false, nowMs) : undefined
      this.live.publish(ranked, nowMs, true)
    } else if (this.ocrOnly) {
      this.lastCoherentSnapshot = undefined
      this.live.clear()
    } else {
      this.lastCoherentSnapshot = undefined
    }
    this.host.onStateSync()
  }

  toggleSecondColor(): void {
    if (this.secondRgb.length === 3) {
      this.secondRgb = []
    } else if (this.rgb.length === 3) {
      this.secondRgb = [this.rgb[0], this.rgb[1], this.rgb[2]]
    }
    this.ocrOnly = false
    this.rerank()
  }

  toggleOcrOnly(): void {
    if (this.ocrUnsupported) return
    this.ocrOnly = !this.ocrOnly
    this.rerank()
  }

  dismissToken(tokenId: string): boolean {
    if (this.ocrAcc.dismiss(tokenId)) {
      this.ocrTokens = this.ocrAcc.visibleTokens()
      this.rerank()
      return true
    }
    return false
  }

  sample(capture: boolean): Promise<void> {
    const ticket = this.clock.begin(this.host.now(), capture)
    if (!ticket) return this.pending
    this.busy = capture
    if (capture) {
      this.setShutterNotice('none')
    }
    this.host.onStateSync()
    const token = this.generation
    const shouldOcr = !this.ocrUnsupported && ticket.ocr
    let published = false
    const publishOnce = (payload: SnapFrozenPayload): void => {
      if (published) return
      published = true
      this.host.onMatches(payload)
    }

    this.pending = this.pending.then(async () => {
      if (!this.clock.valid(ticket)) return
      const frame = await this.host.captureFrame(shouldOcr)
      try {
        if (!this.clock.valid(ticket)) return
        if (!shouldOcr && this.host.probeMatte) {
          await this.host.probeMatte(frame, () => this.clock.valid(ticket))
          if (!this.clock.valid(ticket)) return
        }
        const swatch = await this.host.sampleSwatch(frame)
        if (!this.clock.valid(ticket)) return

        let nextOcrChecked = this.ocrChecked
        let nextOcrUnsupported = this.ocrUnsupported
        let nextOcrOnly = this.ocrOnly
        let nextOverlapAtMs = this.lastTextOverlapAtMs
        let ocrResult: OcrResult | undefined = undefined

        if (shouldOcr) {
          ocrResult = await this.host.recognizeOcr(frame)
          if (!this.clock.valid(ticket)) return
          nextOcrChecked = true
          if (ocrResult.status === OcrStatus.Unsupported) {
            nextOcrUnsupported = true
            nextOcrOnly = false
            nextOverlapAtMs = 0
          } else if (!ocrResult.transientError) {
            if (ocrResult.crosshairOverlapsText) {
              nextOverlapAtMs = this.host.now()
            } else if (!ocrResult.text) {
              nextOverlapAtMs = 0
            }
          }
        }

        // Commit signals atomically only after frame sampling + OCR complete without error.
        this.highGlareRatio = swatch.highGlareRatio
        this.ocrChecked = nextOcrChecked
        this.ocrUnsupported = nextOcrUnsupported
        this.ocrOnly = nextOcrOnly
        this.lastTextOverlapAtMs = nextOverlapAtMs
        if (ocrResult && ocrResult.status !== OcrStatus.Unsupported && !ocrResult.transientError) {
          // F16: Always advance accumulator on real OCR passes (including empty text '') so weak tokens expire.
          this.latchOcrText(ocrResult.text)
        }
        this.rgb = [swatch.rgb.r, swatch.rgb.g, swatch.rgb.b]
        this.warmUntil = 0
        this.failures = 0

        const rankTime = this.host.now()
        const ranked = this.runMatcher(rankTime)
        const coherent = this.buildSnapshot(ranked, false, rankTime)
        // R12: Clear cached snapshot when a valid live frame produces empty candidates so a later
        // shutter failure cannot resurrect an even older non-empty frame.
        this.lastCoherentSnapshot = ranked.length > 0 ? coherent : undefined
        // R12: Never clear shutterNotice === 'retry' on ordinary background preview ticks; clear only on
        // explicit shutter press, explicit dismiss, clearSignals(), or stop().
        if (capture && this.shutterNotice !== 'none') {
          this.setShutterNotice('none')
        }
        this.host.onBestCandidate?.(ranked[0]?.variant.id ?? '')
        this.live.publish(ranked, rankTime, capture)
        this.host.onStateSync()
        if (capture) {
          publishOnce(this.clonePayload(coherent, false))
        }
      } finally {
        // F17: Isolate release() so a rejection can never fall into shutter fallback or double-publish matches.
        try {
          await frame.release()
        } catch {
          hilog.warn(VISION_DOMAIN, VISION_TAG, 'Frame release failed')
        }
      }
    }).catch(() => {
      if (!this.clock.valid(ticket)) return
      if (capture) {
        if (published) return
        if (this.lastCoherentSnapshot && this.lastCoherentSnapshot.candidates.length > 0) {
          // F17: Publish only the coherent same-frame cached snapshot marked as previous frame.
          this.setShutterNotice('previous_frame')
          this.host.onStateSync()
          publishOnce(this.clonePayload(this.lastCoherentSnapshot, true))
        } else {
          // F17: Show clear retryable notice when no coherent snapshot is available.
          this.setShutterNotice('retry')
          this.host.onStateSync()
        }
        return
      }
      if (this.host.now() > this.warmUntil && ++this.failures >= 3) {
        this.host.onPreviewFailed()
      }
    }).finally(() => {
      const next = this.clock.finish(ticket)
      if (token === this.generation) {
        this.busy = false
        this.host.onStateSync()
      }
      if (next) this.sample(true)
    })
    return this.pending
  }
}
