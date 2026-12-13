// SPDX-License-Identifier: GPL-3.0-or-later
import { check, equal, hex, text, view } from '../../Bytes'
import type { MifareTagIo } from '../../io/MifareTagIo'
import { authenticate, block, factoryKey, reconnect } from '../../io/MifareTagIo'
import { SnapmakerHkdf } from './SnapmakerHkdf'
import { sha256 } from '../crypto/PureCrypto'
import { AccessBits, AccessBitMode } from '../ams/AccessBitMode'
// Public RSA moduli in U1 key-version order, exponent 65537 (Android SnapmakerSignature.kt).
const moduli: string[] = [
  '0xf28105ed8b8a3bceb74db5319ebbd81f5245aef0a731aa66f07a3de762a57cd59b7fa2040cc957e9026906ebd492b9235a92c9250bab2162f728578b5210a13cead87621ab76c525a7860ed37ee22d29609b3a357547606dac00706a31d4fbd1fcd6b0e400e26ee6cedab378f56411f81931c6282fa161d215eb5aa0c0acc10e41fe78aaddbca1ce4b6099639cbfbd45e321707318af17c47eb3481204be22ff5ccd79251991bbcfe3f4f4074f22dc3f9ee9f97dc690a720d6773fd396731fa9dd2076a384dd98078a5788644fd9fba3efce5abf767f1eaa6e234a26bd38a0c86b46c14aeb0ee18ada769fc4464bae30f6586da659c1831b5b831018c949e9ab',
  '0xf276ed40d0016dce4f932cc8d00e66547fc4f32db75a57748b292f4cea016093ab3f0243997b274b2c97f3836feafa12afc158bf715bd92a9274e8102c5aa9057be7b577b0f2b3e9ab92e5f204b32d1c44d55984395b595824c9e16c70c22efdaeb166a5afe702d51e6192068a2b9dc363330875d6e46ddcd455a14340bcbd450c7c14179869e81c6b2e97a47cc6577a08309663c89afc5bdf47e282b4c467558c9882e62cab8ace0d624788508e79fe0565ca27511dd14e1d288efabbf02b0793de20a3189d5b366829c567bd68616ce8b14e3537ed6e090c40843ae8b739b30cbc9933c64668d62ae5007ee34e23ea84ff7853f25b443a4194738e9faedb19',
  '0xc5940f61ec3030568f95c107abe487412d42d4d855980698e7aab12f21c9e1a35cda259d0b1e3ff59298e022fac647820fcf199ddbffc73226a6545da00ce8c210f8ed59b88aeabcf8da87508f276ba21277e319fceebf7a8fe081a119057f2547e61fd2a7d6b67b6c23d7e550ea099aad485ef357a8ec5f95498fc9f7d3e3441290037846bdec701de8ce5c6e2597a158cfe55266751f93d00f002ab0cd13463e8287356651b4afc04bdb0d3c295e4a4c0340b9fff396d13fff20a0c4058c4497ddbcbd86eb68b4434487ad81d683a3eefbfb3b5f3afe00c8ffe2a62929ac7c085a2ef281ae4a517abf5e934fcba70f212643fbf2c15090712c42eca5110fad',
  '0xbcaf1c27278579390582448b08202012047d280bc81e6bcaf0245db67f96e8f8886cdd38305220f238985bfddfabe01c04514ca3e1ed4768329bc24d571d8844323859d7db47fd206881e3390e353b09579aaa92903b059a3c5523a6c34596291e439f902fbd562d408a2e25fd8abd3bbb3eda3e333fd1a85165893dbde65b4ed5bbe1271c1fd722e6a80c9550012fa8bf7c53a2d09e29d71d8324a734fe6090ebd652f5adc0d42574245c4347a8de3e513bee09e0844ad89f2aec1add57f81b25413f0413c83ae5113cbccd2493b7c20c783c4c256f9b981142f7e4044becdccbf193b179bcece47e2d5ee5ab06100bc3a3b7dd37e0dd39939b0476254a6fed',
  '0xbda7e193b05d6f717ee41f70ed85ef721acdce5d3d42465cdbb34bc4bd158918ad190857f4a0bfc5583e5e404623c5df8a80306242778d883099c8b980938ba1f3f2357705b6fb73ab635936e0d9636ea4aeb5cb391852d68f2e7bdd9107680cf7645cda179656bb2f2f270d9764333948d4106996a52328f7cc48b20913649e1a63159537ceb2aa49ce7075694e672be5205107dd0af614d1b6c68c0fdece15855cec003f4c6c2a1493a75d7cd67335ad83b914636bea087c2cbcab371bf10814a3887b59f7ed5f7839cc474f2482728f4a73a6346c6148c08aee8a71f55a4155b7a4c0ce8fb465d672e52ab8f77006f72d516799d88f9a9499cd4f326ac383',
  '0xc5677177ba9ea2e4856d9d9295dbf76a90eb800ba93988834643bce42faa91969eccecea5b412c395d31ee71bfb26c3ef9345f1f21882b881709d83525f3515988ea72445d9cb60ccc6743936e1557905baec82c91ad2fd0ecb5b9ccf7098bbe176d9a8acd343aa2b4318d01f7a308fc1ff4a51493008cb1bc2e8b8e11f2f036323dda8d17d10c8a429f01f727ef2b6c1f53e8492195b6b66ac8d7b938bad6c80c3e150b1383f54525c6313d3409d729b04260c274a800a5edcf55a8f262cc28200ed1d12f2e8dabb46801443b77541831308ce9da1dfc05960dce28c1494f1736b25fd6101f31b56b8a9741ae7f4567cd627a9e8c6a7ff0e268dd5fb871b403',
  '0xa85f9824d1cb1c2e9cdb9a130e03609626a15315813d2920821b75fe026ee6f0510ca5849fa8bf46e28015d4ceb07f8796faf9a969acedb0541f1efc50c17e145d4dabdb5be23845baaab81d6b0106336753a3b42611538ca254da7b9d9a985796974b41f70a48860c41eefde461cb8b387c5ac3537131cd341923862ef2e1ce1152a9c9b28d0beafadfd01dc407ff430d4262b6bc1fc3ed7f3ab28e11510feb6e2c11af34d9c1df6fe046f732815e3170cd809817d8167b2f72780dd403b11898fa6a03596a36ff26d2bed88d9e27b860438ecf805da1ad76aad6dc852d914176bd6c0d4919dc6dc5e2de635fcec96bb4f86c0d5005922e2f0d2c3bc8d86ddb',
  '0xb8a5910934e0c4f96d7df9561dd86ed884f1582fcb4c497b3ad6ad35616130541917627948dff8e5b8c7eb120f4dc0e09534a5dbf50c0b50ffba08aafa3d3374649d13bc67dd94b32d3302c20464bd799df1a42069f0586c1ec4ea8020bacfba9515d93f09cc7d901ed32689347cadd5677c65495163b04748f3ed986d65895133c684dbeaeac1ea62b8f6bdb8fa80bbc5aeb9ab935276565649379a2b85ed0d55438b07bebae6cd4e6e7d2a75402a004c35ddea37de36a47e9fa3f741cfef81cc95441bfa897b01d44c664078897e0a0aa14846e610882896c0e068a63df5959ad85589768fa88588668dcf764f207d916c3ac88c1ecfeb6545492cb0b1ad4b',
  '0xb7b5ce4ece8fdb107cbfcff1595751c1579fa614435d2bafef844e6edaf4a702d373b072b64703c3cafad0134fbfd8460e95b64b5b33c6a4bcc7811a3873fbf35a8da485142e551d5f1b72d51be949d7d16f4e38929c25ec0fece0e11a924c89645d5e77e42d7b516a3850c3219fa583e0a8f058cec168b1a12c88951db69843fbafa63df062f9b674a88645681808048a9b3059beb9e3d9acb23666112f89841d1ac58e8397f2e50d8c4dea38d4670488a3b6f0d065c69bd49c5b6a9355a4f59b603d7ada43e8e206fa24152d0a8fc21541b39ab4a3f10ce2704df3c441b05d8e99f91c64f27635d5faa37ab1fa9099f4d0e09078c60d97671849cce4bbb677',
  '0xcff7790b9169aa5705ecd6d412f04d7e20c9587d0117adcf1301cf897f9c4ba97eab836aa98235ebbbb5a469191895759e38066054ccd3cc7628eeff6e4ea8096706b8a58d33c4e9d7eb6fdd78a83465429c8a4799d531e45f6a71794fb43c7be30424ffe2592d0fec2e72ef1dc5776136b3e797e9cb35541e4817bac755ca74b202ddf2c1659045c8e9decb2919afee742d23e8b0afaf3a8b002bf780c18021dd1be911338d29f4dd4ce4c0123049bf03b3389e78d85a08e2b833f4f13c5372ae141161c02f862649bbeb7296a26c54ffa069616f12515e164c5c1ef6171dd24f9492e361e4f9d619bfa5d965dbac982e1a5e05ad229c7c12aafe03de31593d'
]

export class SnapmakerBackup {
  private raw: Uint8Array
  constructor(data48: Uint8Array) {
    check(data48.length === 768, 'Expected 48 blocks')
    this.raw = data48.slice()
  }
  data48(): Uint8Array {
    return this.raw.slice()
  }
  signatureBytes(): Uint8Array {
    return this.raw.slice(480, 736)
  }
  firmwareDump(): Uint8Array {
    const keys = SnapmakerHkdf.deriveKeys(this.raw.slice(0, 4)),
      dump = new Uint8Array(1024)
    for (let i = 0; i < 16; i++) {
      dump.set(this.raw.subarray(48 * i, 48 * i + 48), 64 * i)
      dump.set(
        AccessBits.trailer(keys.keyA(i), AccessBitMode.BAMBU_ORIGINAL_878787, keys.keyB(i)),
        64 * i + 48
      )
    }
    return dump
  }
  static fromSectorDump(b: Uint8Array): SnapmakerBackup {
    check(b.length === 1024, 'Expected 1K dump')
    const data = new Uint8Array(768)
    for (let i = 0; i < 16; i++) data.set(b.subarray(64 * i, 64 * i + 48), 48 * i)
    return new SnapmakerBackup(data)
  }
  verify(version: number): string {
    const sig = this.signatureBytes()
    if (!sig.some((v: number) => v !== 0)) return 'ABSENT'
    if (!moduli[version]) return 'UNKNOWN_KEY'
    const n = BigInt(moduli[version]),
      s = BigInt('0x' + hex(sig))
    if (s >= n) return 'INVALID'
    let value = s
    for (let i = 0; i < 16; i++) value = (value * value) % n
    const encoded = ((value * s) % n).toString(16).padStart(512, '0').toUpperCase()
    const digest = hex(sha256(this.firmwareDump().slice(0, 640)))
    return encoded === '0001' + 'FF'.repeat(202) + '003031300D060960864801650304020105000420' + digest
      ? 'VALID'
      : 'INVALID'
  }
}

export interface SnapmakerTagData {
  uidHex: string
  vendor: string
  manufacturer: string
  version: number
  mainTypeCode: number
  subTypeCode: number
  mainType: string
  subType: string
  tray: number
  colorsRgb: string[]
  alpha: number
  sku: number
  diameterMm: number
  weightG: number
  lengthMeters: number
  dryingTempC: number
  dryingTimeHours: number
  maxHotendC: number
  minHotendC: number
  bedType: number
  bedTempC: number
  firstLayerTempC: number
  otherLayerTempC: number
  manufactureDate: string
  rsaKeyVersion: number
  signature: string
  stockFirmwareReadOnly: boolean
}

export interface SnapmakerReadResult {
  data: SnapmakerTagData
  backup: SnapmakerBackup
  usesDerivedKeys: boolean
}

function field(b: Uint8Array, i: number, n: number): string {
  const s = text(b, i, n).replace(/\0+$/, '')
  check(/^[ -~]*$/.test(s), 'Invalid U1 field')
  return s
}

export class SnapmakerTagDecoder {
  static decode(b: Uint8Array): SnapmakerTagData {
    const backup = new SnapmakerBackup(b),
      d = view(b)
    const u = (i: number): number => d.getUint16(i, true)
    const vendor = field(b, 16, 16),
      manufacturer = field(b, 32, 16),
      date = field(b, 128, 8)
    check(
      (vendor + manufacturer).trim().length > 0 &&
        (!date || /^\d{8}$/.test(date)) &&
        b[56] >= 1 &&
        b[56] <= 5,
      'Invalid U1 tag'
    )
    const colors: string[] = []
    for (let i = 0; i < b[56]; i++) colors.push(hex(b.slice(64 + 3 * i, 67 + 3 * i)))
    const main: string[] = ['', 'PLA', 'PETG', 'ABS', 'TPU', 'PVA'],
      sub: string[] = ['Reserved', 'Basic', 'Matte', 'SnapSpeed', 'Silk', 'Support', 'HF', '95A', '95A HF']
    const result: SnapmakerTagData = {
      uidHex: hex(b.slice(0, 4)),
      vendor: vendor,
      manufacturer: manufacturer,
      version: u(48),
      mainTypeCode: u(50),
      subTypeCode: u(52),
      mainType: main[u(50)] || 'Unknown (' + u(50) + ')',
      subType: sub[u(52)] || 'Unknown (' + u(52) + ')',
      tray: u(54),
      colorsRgb: colors,
      alpha: 255 - b[57],
      sku: d.getUint32(80, true),
      diameterMm: u(96) / 100,
      weightG: u(98),
      lengthMeters: u(100),
      dryingTempC: u(112),
      dryingTimeHours: u(114),
      maxHotendC: u(116),
      minHotendC: u(118),
      bedType: u(120),
      bedTempC: u(122),
      firstLayerTempC: u(124),
      otherLayerTempC: u(126),
      manufactureDate: date,
      rsaKeyVersion: u(136),
      signature: backup.verify(u(136)),
      stockFirmwareReadOnly: true
    }
    return result
  }
  static async probeAndRead(io: MifareTagIo): Promise<SnapmakerReadResult> {
    try {
      await io.connect()
      check(io.getSectorCount() === 16, 'Expected Classic 1K')
      const keys = SnapmakerHkdf.deriveKeys(io.uid),
        b = new Uint8Array(768)
      const derived = await io.authenticateSector(0, keys.keyA(0), true)
      if (!derived) await reconnect(io)
      for (let s = 0; s < 16; s++) {
        if (s !== 0 || !derived) await authenticate(io, s, derived ? keys.keyA(s) : factoryKey())
        for (let j = 0; j < 3; j++) b.set(await block(io, s * 4 + j), 48 * s + j * 16)
      }
      check(equal(io.uid, b.slice(0, 4)), 'U1 UID mismatch')
      const result: SnapmakerReadResult = {
        data: SnapmakerTagDecoder.decode(b),
        backup: new SnapmakerBackup(b),
        usesDerivedKeys: derived
      }
      return result
    } finally {
      await io.close()
    }
  }
}
