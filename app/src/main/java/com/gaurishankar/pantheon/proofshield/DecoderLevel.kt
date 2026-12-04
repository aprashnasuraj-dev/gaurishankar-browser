package com.gaurishankar.pantheon.proofshield

/**
 * Highest decoding capability actually demonstrated for an observation.
 * A level is evidence coverage, not a claim that unavailable or encrypted data was decoded.
 */
enum class DecoderLevel(val label: String) {
    D0_METADATA("metadata/hash only"),
    D1_STRUCTURED_TEXT("JSON/form/text"),
    D2_COMMON_TRANSFORMS("gzip/deflate/base64/hex"),
    D3_TYPED_BINARY("known CBOR/MessagePack/protobuf adapter"),
    D4_OPAQUE_ENVELOPE("opaque encrypted/application envelope"),
    D5_SIGNED_PROVIDER("signed provider adapter")
}
