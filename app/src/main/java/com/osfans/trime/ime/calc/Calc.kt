// SPDX-FileCopyrightText: 2026 Yushu
//
// SPDX-License-Identifier: GPL-3.0-or-later

package com.osfans.trime.ime.calc

/**
 * 手写递归下降算式求值器，不依赖任何外部库、不使用 eval。
 * 支持 + - * / % ( )、小数、正负号，以及全角/宽字符号的归一化。
 * 除零返回 null；无法解析返回 null。
 */
object Calc {
    private val fullWidthDigits =
        mapOf(
            '０' to '0', '１' to '1', '２' to '2', '３' to '3', '４' to '4',
            '５' to '5', '６' to '6', '７' to '7', '８' to '8', '９' to '9',
        )

    /** 归一化：全角数字→半角、×→*、÷→/、全角括号→半角、全角加减；逗号（含全角）直接丢弃。 */
    private fun normalize(src: String): String {
        val sb = StringBuilder(src.length)
        for (c in src) {
            when {
                fullWidthDigits.containsKey(c) -> sb.append(fullWidthDigits[c])
                c == '×' -> sb.append('*')
                c == '÷' -> sb.append('/')
                c == '，' || c == ',' -> {} // 逗号（含全角）直接丢弃，千分位/分隔逗号不再干扰解析
                c == '（' -> sb.append('(')
                c == '）' -> sb.append(')')
                c == '＋' -> sb.append('+')
                c == '－' -> sb.append('-')
                else -> sb.append(c)
            }
        }
        return sb.toString()
    }

    /** 把光标前取到的末尾连续算式片段解析成结果；null 表示算不出。 */
    fun eval(rawExpr: String): Double? {
        val expr = normalize(rawExpr).replace(",", "").replace(" ", "")
        if (expr.isEmpty()) return null
        val parser = Parser(expr)
        val value = runCatching { parser.parseExpression() }.getOrNull() ?: return null
        // 解析必须吃完整段，否则视为非法
        if (!parser.isEnd()) return null
        return value
    }

    /** 结果格式化：整数不带小数点；小数最多 6 位并去掉末尾 0。 */
    fun format(value: Double): String {
        if (value.isNaN() || value.isInfinite()) return "∞"
        val rounded = "%.6f".format(java.util.Locale.US, value).trimEnd('0')
        val trimmed =
            if (rounded.endsWith('.')) {
                rounded.dropLast(1)
            } else {
                rounded
            }
        // 避免 -0
        if (trimmed == "-0" || trimmed == "0") return "0"
        return trimmed
    }

    private class Parser(
        private val s: String,
    ) {
        private var pos = 0

        fun isEnd(): Boolean = pos >= s.length

        private fun peek(): Char? = if (pos < s.length) s[pos] else null

        private fun next(): Char = s[pos++]

        private fun skipWs() {
            while (pos < s.length && s[pos] == ' ') pos++
        }

        /** 解析表达式（含 + - 优先级最低）。 */
        fun parseExpression(): Double {
            var value = parseTerm()
            while (true) {
                skipWs()
                when (peek()) {
                    '+' -> {
                        next()
                        value += parseTerm()
                    }
                    '-' -> {
                        next()
                        value -= parseTerm()
                    }
                    else -> return value
                }
            }
        }

        /** 解析项（* / % 优先级高于 + -）。 */
        private fun parseTerm(): Double {
            var value = parseFactor()
            while (true) {
                skipWs()
                when (peek()) {
                    '*' -> {
                        next()
                        value *= parseFactor()
                    }
                    '/' -> {
                        next()
                        val rhs = parseFactor()
                        if (rhs == 0.0) return Double.NaN
                        value /= rhs
                    }
                    '%' -> {
                        next()
                        val rhs = parseFactor()
                        if (rhs == 0.0) return Double.NaN
                        value %= rhs
                    }
                    else -> return value
                }
            }
        }

        /** 解析因子（数字、括号、一元正负号）。 */
        private fun parseFactor(): Double {
            skipWs()
            when (peek()) {
                '+' -> {
                    next()
                    return parseFactor()
                }
                '-' -> {
                    next()
                    return -parseFactor()
                }
                '(' -> {
                    next()
                    val v = parseExpression()
                    skipWs()
                    if (peek() == ')') {
                        next()
                        return v
                    }
                    throw IllegalArgumentException("missing )")
                }
                else -> return parseNumber()
            }
        }

        private fun parseNumber(): Double {
            skipWs()
            val start = pos
            if (peek() == '.') {
                next()
            } else if (peek()?.isDigit() == true) {
                while (peek()?.isDigit() == true) next()
            } else {
                throw IllegalArgumentException("expected number")
            }
            if (peek() == '.') {
                next()
                while (peek()?.isDigit() == true) next()
            }
            val numStr = s.substring(start, pos)
            if (numStr.isEmpty() || numStr == ".") throw IllegalArgumentException("bad number")
            return numStr.toDouble()
        }
    }
}
