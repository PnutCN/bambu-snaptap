// SPDX-License-Identifier: GPL-3.0-or-later
package com.bambusnaptap.nfc.protocols.openspool

import com.bambusnaptap.nfc.protocols.nfcv.Ndef
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

data class OpenSpoolData(
    val type: String,
    val colorHex: String,
    val brand: String,
    val minTemp: Int,
    val maxTemp: Int,
) {
    init {
        require(type.isNotBlank() && brand.isNotBlank())
        require(colorHex.matches(Regex("[0-9a-fA-F]{6}")))
        require(minTemp in 0..maxTemp)
    }
}

/** https://github.com/spuder/OpenSpool — v1.0 records use string-valued temperatures. */
object OpenSpoolCodec {
    const val MIME = "application/json"

    fun encodePayload(data: OpenSpoolData) = buildJsonObject {
        put("protocol", "openspool")
        put("version", "1.0")
        put("type", data.type)
        put("color_hex", data.colorHex)
        put("brand", data.brand)
        put("min_temp", data.minTemp.toString())
        put("max_temp", data.maxTemp.toString())
    }.toString().encodeToByteArray()

    fun decodePayload(payload: ByteArray): OpenSpoolData =
        parse(payload.decodeToString(throwOnInvalidSequence = true))

    private fun parse(json: String): OpenSpoolData {
        val fields = Json.parseToJsonElement(json).jsonObject
        fun field(name: String, numeric: Boolean = false): String {
            val value = fields[name]
            require(value is JsonPrimitive && (value.isString || numeric && value.content.toIntOrNull() != null))
            return value.content
        }
        require(field("protocol") == "openspool" && field("version") == "1.0")
        return OpenSpoolData(
            field("type"), field("color_hex"), field("brand"),
            field("min_temp", true).toInt(), field("max_temp", true).toInt(),
        )
    }

    fun encodeNdef(data: OpenSpoolData, textRecord: Boolean = false): ByteArray {
        val payload = encodePayload(data)
        return if (textRecord) Ndef.record(1, "T", byteArrayOf(2, 101, 110) + payload)
        else Ndef.mime(MIME, payload)
    }

    fun decodeNdef(message: ByteArray): OpenSpoolData {
        val record = Ndef.find(message, MIME, allowText = true)
        val payload = message.sliceArray(record.range)
        if (record.tnf == 2) return decodePayload(payload)
        require(payload.isNotEmpty())
        val status = payload[0].toInt() and 255
        val offset = 1 + (status and 63)
        require(status and 64 == 0 && offset < payload.size)
        val text = payload.copyOfRange(offset, payload.size)
        return if (status and 128 != 0) parse(Charsets.UTF_16.newDecoder()
            .decode(java.nio.ByteBuffer.wrap(text)).toString()) else decodePayload(text)
    }

    fun encodeTlv(data: OpenSpoolData, textRecord: Boolean = false) = Ndef.tlv(encodeNdef(data, textRecord))
    fun decodeTlv(bytes: ByteArray) = decodeNdef(bytes.sliceArray(Ndef.messageRange(bytes)))
}
