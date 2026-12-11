// SPDX-FileCopyrightText: 2026 Yushu
//
// SPDX-License-Identifier: GPL-3.0-or-later

package com.osfans.trime.handwriting

import java.io.DataInputStream
import java.io.EOFException
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.sqrt

/**
 * 纯 Kotlin 移植的 Zinnia v1 单字手写识别器。
 *
 * 算法来源：Zinnia (https://github.com/taku910/zinnia)，BSD-3-Clause，
 * Copyright (c) 2005-2007 Taku Kudo。特征方程移植自上游 `zinnia/feature.cpp`
 * 与 `zinnia/recognizer.cpp`（上游 commit 581faa8f6f15e4a7b21964be3a5ec36265c80e5b）。
 * 完整许可文本见 assets/models/handwriting/ZINNIA-COPYING。
 *
 * 模型格式（Zinnia v1 / DIC 版本 1）：
 * ```
 * u32  magic   = 文件长度 xor 0x0ef71821
 * u32  version = 1
 * u32  classCount
 * 重复 classCount 次:
 *   char[16] label   // UTF-8，NUL 补齐
 *   f32    bias
 *   重复: u32 index, f32 weight，直到 index == -1
 * ```
 */
class ZinniaRecognizer private constructor(
    private val labels: Array<String>,
    /** 每个类别的稀疏权重，按 feature index 升序。 */
    private val weights: Array<IntArray>,
    private val weightValues: Array<FloatArray>,
    private val biases: FloatArray,
) {

    /** 类别总数（本项目简中 light 模型为 6763）。 */
    val classCount: Int get() = labels.size

    /**
     * 识别结果：候选字 + SVM margin 分值（不是概率）。
     */
    data class Candidate(
        val text: String,
        val score: Float,
    )

    /**
     * 识别单字。返回按分数降序排列的候选（最多 [limit] 个）。
     *
     * @param strokes 笔画列表，每笔是若干 (x, y) 点；坐标单位与 [width]/[height] 一致。
     * @param width 书写区域宽度
     * @param height 书写区域高度
     * @param limit 最多返回多少候选
     */
    @Throws(ZinniaFormatException::class)
    fun recognize(
        strokes: List<List<FloatPoint>>,
        width: Float,
        height: Float,
        limit: Int = DEFAULT_LIMIT,
    ): List<Candidate> {
        if (limit <= 0) return emptyList()
        val features = extractFeatures(strokes, width, height)
        if (features.isEmpty()) return emptyList()
        // 预先抽取特征索引与取值，避免在 6763 个类别上重复解析
        val featureIndexes = IntArray(features.size)
        val featureValues = FloatArray(features.size)
        for ((i, f) in features.withIndex()) {
            featureIndexes[i] = f.first
            featureValues[i] = f.second
        }
        val scored = ArrayList<Candidate>(labels.size)
        for (i in labels.indices) {
            var sum = 0.0
            var a = 0
            var b = 0
            val wIdx = weights[i]
            val wVal = weightValues[i]
            while (a < wIdx.size && b < featureIndexes.size) {
                val x = wIdx[a]
                val y = featureIndexes[b]
                if (x == y) {
                    sum += (wVal[a] * featureValues[b]).toDouble()
                    a++
                    b++
                } else if (x < y) {
                    a++
                } else {
                    b++
                }
            }
            scored.add(Candidate(labels[i], (biases[i] + sum).toFloat()))
        }
        scored.sortWith(compareByDescending<Candidate> { it.score }.thenBy { it.text })
        return scored.take(minOf(limit, scored.size))
    }

    /**
     * 把整字居中并等比缩放到 [TARGET_SIZE] 见方的画布里，再识别。
     * 这样笔画坐标与画布实际尺寸无关（适应手写板只有一屏键盘高的情况）。
     */
    @Throws(ZinniaFormatException::class)
    fun recognizeNormalized(
        strokes: List<List<FloatPoint>>,
        limit: Int = DEFAULT_LIMIT,
    ): List<Candidate> {
        val normalized = normalize(strokes) ?: return emptyList()
        return recognize(normalized, TARGET_SIZE.toFloat(), TARGET_SIZE.toFloat(), limit)
    }

    companion object {
        private const val MAGIC = 0x0ef71821
        private const val MODEL_VERSION = 1
        private const val LABEL_BYTES = 16
        private const val MAX_CLASS_COUNT = 65_536
        private const val MAX_FEATURE_INDEX = 2_000_128

        /** 归一化目标画布边长（像素）。 */
        const val TARGET_SIZE = 1000

        /** 默认候选个数。 */
        const val DEFAULT_LIMIT = 16

        /**
         * 解析模型字节，返回可用的识别器。
         * 失败时抛 [ZinniaFormatException]。
         */
        @Throws(ZinniaFormatException::class)
        fun parse(bytes: ByteArray): ZinniaRecognizer {
            val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            val size = bytes.size
            val magic = buffer.int
            if (magic xor MAGIC != size) {
                throw ZinniaFormatException("model size/magic mismatch: magic=$magic size=$size")
            }
            val version = buffer.int
            if (version != MODEL_VERSION) {
                throw ZinniaFormatException("incompatible model version: $version")
            }
            val count = buffer.int
            if (count <= 0 || count > MAX_CLASS_COUNT) {
                throw ZinniaFormatException("invalid class count: $count")
            }
            val labels = arrayOfNulls<String>(count)
            val biases = FloatArray(count)
            val weights = arrayOfNulls<IntArray>(count)
            val values = arrayOfNulls<FloatArray>(count)
            for (i in 0 until count) {
                if (buffer.remaining() < LABEL_BYTES + 8) {
                    throw ZinniaFormatException("truncated model at class $i")
                }
                val raw = ByteArray(LABEL_BYTES)
                buffer.get(raw)
                val end = raw.indexOf(0)
                val label = String(raw, 0, if (end < 0) LABEL_BYTES else end, Charsets.UTF_8)
                if (label.isEmpty()) {
                    throw ZinniaFormatException("empty label at class $i")
                }
                labels[i] = label
                biases[i] = buffer.float
                val idx = ArrayList<Int>(256)
                val weightList = ArrayList<Float>(256)
                var previous = -1
                while (true) {
                    if (buffer.remaining() < 8) {
                        throw ZinniaFormatException("truncated weight list at class $i")
                    }
                    val featureIndex = buffer.int
                    val weight = buffer.float
                    if (featureIndex == -1) break
                    if (featureIndex < 0 || featureIndex > MAX_FEATURE_INDEX) {
                        throw ZinniaFormatException("invalid feature index $featureIndex at class $i")
                    }
                    if (featureIndex <= previous) {
                        throw ZinniaFormatException("unsorted feature index at class $i")
                    }
                    previous = featureIndex
                    idx.add(featureIndex)
                    weightList.add(weight)
                }
                weights[i] = idx.toIntArray()
                values[i] = weightList.toFloatArray()
            }
            if (buffer.hasRemaining()) {
                throw ZinniaFormatException("unexpected model trailer: ${buffer.remaining()} bytes")
            }
            @Suppress("UNCHECKED_CAST")
            return ZinniaRecognizer(
                labels = labels as Array<String>,
                weights = weights as Array<IntArray>,
                weightValues = values as Array<FloatArray>,
                biases = biases,
            )
        }

        /** 识别器最多接受多少笔画。 */
        const val MAX_STROKES = 64

        /** 单笔最多接受多少点。 */
        const val MAX_POINTS_PER_STROKE = 4096

        /** 所有笔画合计最多多少点。 */
        const val MAX_TOTAL_POINTS = 32_768

        /** 从流中读取模型字节。 */
        @Throws(ZinniaFormatException::class)
        fun readAll(input: InputStream): ByteArray = try {
            DataInputStream(input).use { stream ->
                val out = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val n = stream.read(buffer)
                    if (n < 0) break
                    out.write(buffer, 0, n)
                }
                out.toByteArray()
            }
        } catch (e: EOFException) {
            throw ZinniaFormatException("truncated model stream", e)
        } catch (e: Exception) {
            throw ZinniaFormatException("cannot read model stream", e)
        }

        /**
         * 把笔画整体居中并等比缩放到 [TARGET_SIZE] 见方（留 10% 边距）。
         * 只做整体变换，不单独归一化每一笔（保持笔画相对位置关系）。
         */
        fun normalize(strokes: List<List<FloatPoint>>): List<List<FloatPoint>>? {
            if (strokes.isEmpty()) return null
            var minX = Float.MAX_VALUE
            var minY = Float.MAX_VALUE
            var maxX = -Float.MAX_VALUE
            var maxY = -Float.MAX_VALUE
            var total = 0
            for (stroke in strokes) {
                if (stroke.isEmpty()) continue
                total += stroke.size
                if (total > MAX_TOTAL_POINTS) return null
                for (p in stroke) {
                    if (!p.x.isFinite() || !p.y.isFinite()) return null
                    if (p.x < minX) minX = p.x
                    if (p.y < minY) minY = p.y
                    if (p.x > maxX) maxX = p.x
                    if (p.y > maxY) maxY = p.y
                }
            }
            if (total == 0) return null
            val span = maxOf(maxX - minX, maxY - minY)
            // 单点/极小的笔迹按原尺寸摆放，避免放大成噪声
            val scale = if (span > 0f) (TARGET_SIZE * 0.9f) / span else 1f
            val cx = minX + (maxX - minX) * 0.5f
            val cy = minY + (maxY - minY) * 0.5f
            val offset = TARGET_SIZE * 0.5f
            return strokes.map { stroke ->
                stroke.map { p ->
                    FloatPoint(
                        (p.x - cx) * scale + offset,
                        (p.y - cy) * scale + offset,
                    )
                }
            }
        }

        /**
         * 特征提取，移植自 Zinnia `zinnia/feature.cpp`。
         * 返回按 feature index 升序排列的 (index, value) 列表。
         */
        @Throws(ZinniaFormatException::class)
        fun extractFeatures(
            strokes: List<List<FloatPoint>>,
            width: Float,
            height: Float,
        ): List<Pair<Int, Float>> {
            if (!width.isFinite() || !height.isFinite() || width <= 0f || height <= 0f) {
                throw ZinniaFormatException("invalid ink dimensions")
            }
            if (strokes.isEmpty() || strokes.size > MAX_STROKES) {
                throw ZinniaFormatException("invalid stroke count: ${strokes.size}")
            }
            var total = 0
            for (stroke in strokes) {
                if (stroke.isEmpty() || stroke.size > MAX_POINTS_PER_STROKE) {
                    throw ZinniaFormatException("invalid stroke size: ${stroke.size}")
                }
                total += stroke.size
                for (p in stroke) {
                    if (!p.x.isFinite() || !p.y.isFinite() ||
                        p.x < 0f || p.y < 0f || p.x > width || p.y > height
                    ) {
                        throw ZinniaFormatException("ink point out of bounds")
                    }
                }
            }
            if (total > MAX_TOTAL_POINTS) {
                throw ZinniaFormatException("too many ink points: $total")
            }
            val output = ArrayList<Pair<Int, Float>>(1024)
            // bias 项
            output.add(0 to 1.0f)
            // 归一化到 [0,1]
            val nodes = strokes.map { stroke ->
                stroke.map { Node(it.x / width, it.y / height) }
            }
            var previous: Node? = null
            for ((sid, ns) in nodes.withIndex()) {
                val pairs = ArrayList<NodePair?>(64)
                getVertex(ns, 0, ns.size - 1, 0, pairs)
                makeVertexFeature(sid, pairs, output)
                previous?.let { makeMoveFeature(sid, it, ns[0], output) }
                previous = ns[ns.size - 1]
            }
            output.add(2_000_000 to nodes.size.toFloat())
            output.add((2_000_000 + nodes.size) to 10.0f)
            output.sortBy { it.first }
            return output
        }

        private class Node(val x: Float, val y: Float)

        private class NodePair(val first: Node, val last: Node)

        /**
         * 递归查找笔画中的特征顶点。移植自 `Features::getVertex`。
         */
        private fun getVertex(
            nodes: List<Node>,
            from: Int,
            to: Int,
            id: Int,
            pairs: ArrayList<NodePair?>,
        ) {
            while (pairs.size <= id) pairs.add(null)
            pairs[id] = NodePair(nodes[from], nodes[to])
            if (from == to) return
            val first = nodes[from]
            val last = nodes[to]
            val a = last.x - first.x
            val b = last.y - first.y
            val c = last.y * first.x - last.x * first.y
            var max = -1.0f
            var best = -1
            for (i in from until to) {
                val n = nodes[i]
                val dist = abs((a * n.y) - (b * n.x) + c)
                if (dist > max) {
                    max = dist
                    best = i
                }
            }
            val denominator = a * a + b * b
            if (denominator == 0f) return
            val error = max * max / denominator
            if (error > 0.001f && best > from && best < to) {
                getVertex(nodes, from, best, id * 2 + 1, pairs)
                getVertex(nodes, best, to, id * 2 + 2, pairs)
            }
        }

        private fun makeBasicFeature(
            offset: Int,
            first: Node,
            last: Node,
            output: ArrayList<Pair<Int, Float>>,
        ) {
            val dx = last.x - first.x
            val dy = last.y - first.y
            output.add((offset + 1) to 10f * distance(first, last))
            output.add((offset + 2) to atan2(dy, dx))
            output.add((offset + 3) to 10f * (first.x - 0.5f))
            output.add((offset + 4) to 10f * (first.y - 0.5f))
            output.add((offset + 5) to 10f * (last.x - 0.5f))
            output.add((offset + 6) to 10f * (last.y - 0.5f))
            output.add((offset + 7) to atan2(first.y - 0.5f, first.x - 0.5f))
            output.add((offset + 8) to atan2(last.y - 0.5f, last.x - 0.5f))
            output.add((offset + 9) to 10f * distance2(first))
            output.add((offset + 10) to 10f * distance2(last))
            output.add((offset + 11) to 5f * dx)
            output.add((offset + 12) to 5f * dy)
        }

        private fun makeMoveFeature(
            sid: Int,
            first: Node,
            last: Node,
            output: ArrayList<Pair<Int, Float>>,
        ) = makeBasicFeature(100_000 + sid * 1000, first, last, output)

        private fun makeVertexFeature(
            sid: Int,
            pairs: ArrayList<NodePair?>,
            output: ArrayList<Pair<Int, Float>>,
        ) {
            for (i in pairs.indices) {
                if (i > MAX_CHARACTER_SIZE) break
                val pair = pairs[i] ?: continue
                makeBasicFeature(sid * 1000 + 20 * i, pair.first, pair.last, output)
            }
        }

        private const val MAX_CHARACTER_SIZE = 50

        private fun distance(n1: Node, n2: Node): Float {
            val x = n1.x - n2.x
            val y = n1.y - n2.y
            return sqrt(x * x + y * y)
        }

        private fun distance2(n: Node): Float {
            val x = n.x - 0.5f
            val y = n.y - 0.5f
            return sqrt(x * x + y * y)
        }
    }
}

/** 手写笔迹上的一个点（浮点坐标）。 */
data class FloatPoint(val x: Float, val y: Float)

/** Zinnia 模型格式错误。 */
class ZinniaFormatException(message: String, cause: Throwable? = null) : Exception(message, cause)
