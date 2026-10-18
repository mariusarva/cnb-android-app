package top.maimaioo.cnbapp.android.data.model

import kotlinx.serialization.builtins.nullable
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.KSerializer
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.*

/** CNB 最新代码更新时间在协议中为 convert.NullTime，也兼容直接返回 ISO 字符串。 */
object CnbNullableTimestampSerializer : KSerializer<String?> {
    override val descriptor = String.serializer().nullable.descriptor

    override fun deserialize(decoder: Decoder): String? {
        val element = (decoder as JsonDecoder).decodeJsonElement()
        val time = when (element) {
            is JsonPrimitive -> element
            is JsonObject -> {
                val valid = element["valid"] ?: element["Valid"]
                if ((valid as? JsonPrimitive)?.booleanOrNull == false) null
                else element["time"] ?: element["Time"]
            }
            else -> null
        }
        return (time as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
    }

    override fun serialize(encoder: Encoder, value: String?) {
        (encoder as JsonEncoder).encodeJsonElement(value?.let(::JsonPrimitive) ?: JsonNull)
    }
}
