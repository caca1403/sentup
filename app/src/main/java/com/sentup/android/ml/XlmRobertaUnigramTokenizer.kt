package com.sentup.android.ml

import android.util.JsonReader
import android.util.JsonToken
import java.io.BufferedReader
import java.io.File
import java.io.FileInputStream
import java.io.InputStreamReader
import java.nio.charset.StandardCharsets
import java.text.Normalizer
import kotlin.math.min

/**
 * Streaming SentencePiece/XLM-RoBERTa Unigram tokenizer loaded from HuggingFace
 * `tokenizer.json` without allocating the huge normalizer map in memory.
 */
class XlmRobertaUnigramTokenizer private constructor(
    private val pieceToId: HashMap<String, Int>,
    private val scores: FloatArray,
    private val maxPieceLen: Int,
) {
    data class EncodedBatch(
        val inputIds: LongArray,
        val attentionMask: LongArray,
        val batchSize: Int,
        val seqLen: Int,
    )

    fun encodeText(text: String): IntArray {
        val cleaned = Normalizer.normalize(text.trim(), Normalizer.Form.NFKC)
            .replace(MULTI_SPACE_REGEX, " ")
        if (cleaned.isEmpty()) return IntArray(0)
        val surface = "\u2581" + cleaned.replace(' ', '\u2581')
        val n = surface.length

        val bestScore = FloatArray(n + 1) { Float.NEGATIVE_INFINITY }
        val backLen = IntArray(n + 1) { 1 }
        val backId = IntArray(n + 1) { UNK_ID }
        bestScore[0] = 0f

        for (i in 0 until n) {
            val base = bestScore[i]
            if (base.isInfinite() && base < 0f) continue
            var matchedAny = false
            val upper = min(maxPieceLen, n - i)
            for (len in 1..upper) {
                val sub = surface.substring(i, i + len)
                val id = pieceToId[sub]
                if (id != null) {
                    matchedAny = true
                    val next = base + scores[id]
                    val target = i + len
                    if (next > bestScore[target]) {
                        bestScore[target] = next
                        backLen[target] = len
                        backId[target] = id
                    }
                }
            }
            if (!matchedAny) {
                val next = base + UNK_PENALTY
                val target = i + 1
                if (next > bestScore[target]) {
                    bestScore[target] = next
                    backLen[target] = 1
                    backId[target] = UNK_ID
                }
            }
        }

        val reversed = ArrayList<Int>(n)
        var pos = n
        while (pos > 0) {
            val id = backId[pos]
            val len = backLen[pos].coerceAtLeast(1)
            reversed.add(id)
            pos -= len
        }
        val out = IntArray(reversed.size)
        for (k in reversed.indices) {
            out[k] = reversed[reversed.size - 1 - k]
        }
        return out
    }

    fun encodeNliBatch(
        premise: String,
        hypotheses: List<String>,
        maxLength: Int = 128,
    ): EncodedBatch {
        val premiseIds = encodeText(premise)
        val encodedRows = ArrayList<IntArray>(hypotheses.size)
        var batchMaxLen = 1

        for (hypothesis in hypotheses) {
            val hypIds = encodeText(hypothesis)
            // [CLS]=0, premise..., 2, 2, hypothesis..., 2 -> 4 special tokens
            val availPremise = (maxLength - 4 - hypIds.size).coerceAtLeast(4)
            val keptPremiseCount = min(premiseIds.size, availPremise)
            val maxHypCount = (maxLength - 4 - keptPremiseCount).coerceAtLeast(1)
            val keptHypCount = min(hypIds.size, maxHypCount)
            val rowLen = 4 + keptPremiseCount + keptHypCount
            val row = IntArray(rowLen)
            var idx = 0
            row[idx++] = BOS_ID
            for (p in 0 until keptPremiseCount) row[idx++] = premiseIds[p]
            row[idx++] = EOS_ID
            row[idx++] = EOS_ID
            for (h in 0 until keptHypCount) row[idx++] = hypIds[h]
            row[idx] = EOS_ID
            encodedRows.add(row)
            if (rowLen > batchMaxLen) batchMaxLen = rowLen
        }

        val batchSize = encodedRows.size
        val inputIds = LongArray(batchSize * batchMaxLen) { PAD_ID.toLong() }
        val attentionMask = LongArray(batchSize * batchMaxLen)
        for (b in 0 until batchSize) {
            val row = encodedRows[b]
            val offset = b * batchMaxLen
            for (j in row.indices) {
                inputIds[offset + j] = row[j].toLong()
                attentionMask[offset + j] = 1L
            }
        }
        return EncodedBatch(
            inputIds = inputIds,
            attentionMask = attentionMask,
            batchSize = batchSize,
            seqLen = batchMaxLen,
        )
    }

    fun encodeTextsBatch(
        texts: List<String>,
        maxLength: Int = 128,
    ): EncodedBatch {
        val encodedRows = ArrayList<IntArray>(texts.size)
        var batchMaxLen = 2
        val maxContent = (maxLength - 2).coerceAtLeast(1)

        for (text in texts) {
            val ids = encodeText(text)
            val kept = min(ids.size, maxContent)
            val row = IntArray(2 + kept)
            row[0] = BOS_ID
            for (i in 0 until kept) {
                row[1 + i] = ids[i]
            }
            row[1 + kept] = EOS_ID
            encodedRows.add(row)
            if (row.size > batchMaxLen) batchMaxLen = row.size
        }

        val batchSize = encodedRows.size
        val inputIds = LongArray(batchSize * batchMaxLen) { PAD_ID.toLong() }
        val attentionMask = LongArray(batchSize * batchMaxLen)
        for (b in 0 until batchSize) {
            val row = encodedRows[b]
            val offset = b * batchMaxLen
            for (j in row.indices) {
                inputIds[offset + j] = row[j].toLong()
                attentionMask[offset + j] = 1L
            }
        }
        return EncodedBatch(
            inputIds = inputIds,
            attentionMask = attentionMask,
            batchSize = batchSize,
            seqLen = batchMaxLen,
        )
    }

    companion object {
        const val BOS_ID = 0
        const val PAD_ID = 1
        const val EOS_ID = 2
        const val UNK_ID = 3
        private const val UNK_PENALTY = -20f
        private const val MAX_PIECE_LENGTH_CAP = 32
        private val MULTI_SPACE_REGEX = Regex("\\s+")

        fun loadFromFile(tokenizerJsonFile: File): XlmRobertaUnigramTokenizer {
            val pieceToId = HashMap<String, Int>(262_144)
            val scoreList = ArrayList<Float>(256_000)
            var maxLen = 1

            BufferedReader(
                InputStreamReader(FileInputStream(tokenizerJsonFile), StandardCharsets.UTF_8),
                64 * 1024
            ).use { buffered ->
                JsonReader(buffered).use { reader ->
                    reader.beginObject()
                    while (reader.hasNext()) {
                        val key = reader.nextName()
                        if (key == "model") {
                            readModelObject(reader) { piece, score ->
                                val id = scoreList.size
                                scoreList.add(score)
                                if (piece.isNotEmpty() && !pieceToId.containsKey(piece)) {
                                    pieceToId[piece] = id
                                    if (piece.length in 1..MAX_PIECE_LENGTH_CAP && piece.length > maxLen) {
                                        maxLen = piece.length
                                    }
                                }
                            }
                        } else {
                            reader.skipValue()
                        }
                    }
                    reader.endObject()
                }
            }

            check(scoreList.isNotEmpty()) { "Tokenizer vocab is empty in ${tokenizerJsonFile.name}" }
            val scores = FloatArray(scoreList.size) { i -> scoreList[i] }
            return XlmRobertaUnigramTokenizer(
                pieceToId = pieceToId,
                scores = scores,
                maxPieceLen = maxLen.coerceIn(1, MAX_PIECE_LENGTH_CAP),
            )
        }

        private inline fun readModelObject(
            reader: JsonReader,
            onEntry: (piece: String, score: Float) -> Unit,
        ) {
            reader.beginObject()
            while (reader.hasNext()) {
                val key = reader.nextName()
                if (key == "vocab" && reader.peek() == JsonToken.BEGIN_ARRAY) {
                    reader.beginArray()
                    while (reader.hasNext()) {
                        reader.beginArray()
                        val piece = if (reader.hasNext()) reader.nextString() else ""
                        val score = if (reader.hasNext()) reader.nextDouble().toFloat() else -15f
                        while (reader.hasNext()) reader.skipValue()
                        reader.endArray()
                        onEntry(piece, score)
                    }
                    reader.endArray()
                } else {
                    reader.skipValue()
                }
            }
            reader.endObject()
        }
    }
}
