// SPDX-License-Identifier: GPL-3.0-or-later
package com.bambusnaptap.nfc.protocols.opentag3d

import com.bambusnaptap.data.DumpEntry
import com.bambusnaptap.data.FilamentVariant
import com.bambusnaptap.data.FinishType

internal class FakePageTagIo(size: Int = 504) : PageTagIo {
    val bytes = ByteArray(size)
    var dropWrites = false
    override fun maxUserBytes() = bytes.size
    override fun readPage(page: Int) = bytes.copyOfRange((page - 4) * 4, (page - 3) * 4)
    override fun writePage(page: Int, data: ByteArray) {
        require(data.size == 4)
        if (!dropWrites) data.copyInto(bytes, (page - 4) * 4)
    }
}

internal val sampleVariant = FilamentVariant(
    id = "PLA/PLA Silk/Blue", category = "PLA", material = "PLA Silk",
    nameEn = "Blue", nameZh = "蓝色", finish = FinishType.SILK,
    colorsRgba = listOf("0078BFAA", "AA5544FF"), colorsLab = emptyList(),
    dumps = listOf(DumpEntry(0, "12345678", 1, 750)),
)
