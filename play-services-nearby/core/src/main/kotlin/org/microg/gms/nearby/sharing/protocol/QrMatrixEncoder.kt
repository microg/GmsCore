/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.nearby.sharing.protocol

import java.io.ByteArrayOutputStream

/**
 * Pure-Kotlin ISO/IEC 18004 Byte-mode QR Code matrix generator (Versions 1..10, ECC Low).
 * Used to render Quick Share pairing QR codes offline without external dependencies.
 */
object QrMatrixEncoder {
    private data class VersionSpec(
        val version: Int,
        val dataCodewords: Int,
        val ecCodewordsPerBlock: Int,
        val numBlocksGroup1: Int,
        val alignmentCenters: IntArray
    )

    // Total codewords for ECC Level L from ISO 18004 Table 7 & Table 9 (single/two block versions up to v6).
    private val VERSIONS = listOf(
        VersionSpec(1, 19, 7, 1, intArrayOf()),
        VersionSpec(2, 34, 10, 1, intArrayOf(6, 18)),
        VersionSpec(3, 55, 15, 1, intArrayOf(6, 22)),
        VersionSpec(4, 80, 20, 1, intArrayOf(6, 26)),
        VersionSpec(5, 108, 26, 1, intArrayOf(6, 30)),
        VersionSpec(6, 136, 18, 2, intArrayOf(6, 34))
    )

    private val GF_EXP = IntArray(512)
    private val GF_LOG = IntArray(256)

    init {
        var x = 1
        for (i in 0 until 255) {
            GF_EXP[i] = x
            GF_LOG[x] = i
            x = x shl 1
            if ((x and 0x100) != 0) {
                x = x xor 0x11D
            }
        }
        for (i in 255 until 512) {
            GF_EXP[i] = GF_EXP[i - 255]
        }
    }

    data class Matrix(val size: Int, val modules: BooleanArray) {
        operator fun get(x: Int, y: Int): Boolean = modules[y * size + x]
    }

    fun encodeUtf8(text: String): Matrix {
        val data = text.toByteArray(Charsets.UTF_8)
        // Byte mode: 4-bit mode (0100) + 8-bit count + 8*N payload bits + up to 4 terminator bits
        val spec = VERSIONS.firstOrNull { 12 + data.size * 8 <= it.dataCodewords * 8 }
            ?: throw IllegalArgumentException("Payload too large for QR v1..v6: ${data.size} bytes")

        val size = 17 + spec.version * 4
        val grid = Array(size) { BooleanArray(size) }
        val functionMask = Array(size) { BooleanArray(size) }

        placeFinderPatterns(grid, functionMask, size)
        placeAlignmentPatterns(grid, functionMask, spec.alignmentCenters)
        placeTimingPatterns(grid, functionMask, size)
        // Dark module always at (8, 4 * version + 9)
        setFunctionModule(grid, functionMask, 8, 4 * spec.version + 9, true)
        reserveFormatAndVersionAreas(functionMask, size)

        val interleaved = buildInterleavedCodewords(data, spec)
        placeDataBits(grid, functionMask, size, interleaved)

        var bestMask = 0
        var bestPenalty = Int.MAX_VALUE
        var bestGrid: Array<BooleanArray>? = null

        for (mask in 0 until 8) {
            val candidate = Array(size) { y -> grid[y].clone() }
            applyMask(candidate, functionMask, size, mask)
            placeFormatInfo(candidate, size, mask)
            val penalty = scorePenalty(candidate, size)
            if (penalty < bestPenalty) {
                bestPenalty = penalty
                bestMask = mask
                bestGrid = candidate
            }
        }

        val finalGrid = bestGrid!!
        val flat = BooleanArray(size * size)
        for (y in 0 until size) {
            for (x in 0 until size) {
                flat[y * size + x] = finalGrid[y][x]
            }
        }
        return Matrix(size, flat)
    }

    private fun setFunctionModule(
        grid: Array<BooleanArray>,
        mask: Array<BooleanArray>,
        x: Int,
        y: Int,
        dark: Boolean
    ) {
        grid[y][x] = dark
        mask[y][x] = true
    }

    private fun placeFinderPatterns(grid: Array<BooleanArray>, mask: Array<BooleanArray>, size: Int) {
        val origins = arrayOf(0 to 0, (size - 7) to 0, 0 to (size - 7))
        for ((ox, oy) in origins) {
            for (dy in -1..7) {
                for (dx in -1..7) {
                    val x = ox + dx
                    val y = oy + dy
                    if (x !in 0 until size || y !in 0 until size) continue
                    val dark = dx in 0..6 && dy in 0..6 &&
                        (dx == 0 || dx == 6 || dy == 0 || dy == 6 || (dx in 2..4 && dy in 2..4))
                    setFunctionModule(grid, mask, x, y, dark)
                }
            }
        }
    }

    private fun placeAlignmentPatterns(grid: Array<BooleanArray>, mask: Array<BooleanArray>, centers: IntArray) {
        if (centers.isEmpty()) return
        for (cy in centers) {
            for (cx in centers) {
                if (mask[cy][cx]) continue
                for (dy in -2..2) {
                    for (dx in -2..2) {
                        val dark = kotlin.math.max(kotlin.math.abs(dx), kotlin.math.abs(dy)) != 1
                        setFunctionModule(grid, mask, cx + dx, cy + dy, dark)
                    }
                }
            }
        }
    }

    private fun placeTimingPatterns(grid: Array<BooleanArray>, mask: Array<BooleanArray>, size: Int) {
        for (i in 8 until size - 8) {
            val dark = (i % 2) == 0
            if (!mask[6][i]) setFunctionModule(grid, mask, i, 6, dark)
            if (!mask[i][6]) setFunctionModule(grid, mask, 6, i, dark)
        }
    }

    private fun reserveFormatAndVersionAreas(mask: Array<BooleanArray>, size: Int) {
        for (i in 0..8) {
            if (i != 6) {
                mask[8][i] = true
                mask[i][8] = true
            }
        }
        for (i in size - 8 until size) {
            mask[8][i] = true
            mask[i][8] = true
        }
    }

    private fun buildInterleavedCodewords(data: ByteArray, spec: VersionSpec): ByteArray {
        val bitBuffer = BitWriter()
        bitBuffer.appendBits(0b0100, 4) // Byte mode
        bitBuffer.appendBits(data.size, 8)
        for (b in data) {
            bitBuffer.appendBits(b.toInt() and 0xFF, 8)
        }
        val totalBits = spec.dataCodewords * 8
        val terminator = minOf(4, totalBits - bitBuffer.bitLength)
        if (terminator > 0) bitBuffer.appendBits(0, terminator)
        val alignBits = (8 - (bitBuffer.bitLength % 8)) % 8
        if (alignBits > 0) bitBuffer.appendBits(0, alignBits)

        var padIndex = 0
        while (bitBuffer.bitLength < totalBits) {
            bitBuffer.appendBits(if ((padIndex and 1) == 0) 0xEC else 0x11, 8)
            padIndex++
        }
        val dataBytes = bitBuffer.toByteArray()

        val numBlocks = spec.numBlocksGroup1
        val blockSize = spec.dataCodewords / numBlocks
        val ecLen = spec.ecCodewordsPerBlock
        val genPoly = rsGeneratorPoly(ecLen)

        val blocks = ArrayList<ByteArray>(numBlocks)
        val ecs = ArrayList<ByteArray>(numBlocks)
        var offset = 0
        for (b in 0 until numBlocks) {
            val slice = dataBytes.copyOfRange(offset, offset + blockSize)
            offset += blockSize
            blocks += slice
            ecs += rsRemainder(slice, genPoly)
        }

        val result = ByteArrayOutputStream(spec.dataCodewords + ecLen * numBlocks)
        for (i in 0 until blockSize) {
            for (b in 0 until numBlocks) {
                result.write(blocks[b][i].toInt() and 0xFF)
            }
        }
        for (i in 0 until ecLen) {
            for (b in 0 until numBlocks) {
                result.write(ecs[b][i].toInt() and 0xFF)
            }
        }
        return result.toByteArray()
    }

    private fun placeDataBits(
        grid: Array<BooleanArray>,
        mask: Array<BooleanArray>,
        size: Int,
        codewords: ByteArray
    ) {
        var bitIdx = 0
        val totalBits = codewords.size * 8
        var upward = true
        var right = size - 1
        while (right >= 1) {
            if (right == 6) right = 5
            for (step in 0 until size) {
                val y = if (upward) size - 1 - step else step
                for (dx in 0..1) {
                    val x = right - dx
                    if (!mask[y][x]) {
                        val dark = if (bitIdx < totalBits) {
                            val byteVal = codewords[bitIdx ushr 3].toInt() and 0xFF
                            ((byteVal ushr (7 - (bitIdx and 7))) and 1) != 0
                        } else {
                            false
                        }
                        grid[y][x] = dark
                        bitIdx++
                    }
                }
            }
            upward = !upward
            right -= 2
        }
    }

    private fun applyMask(grid: Array<BooleanArray>, mask: Array<BooleanArray>, size: Int, pattern: Int) {
        for (y in 0 until size) {
            for (x in 0 until size) {
                if (mask[y][x]) continue
                val invert = when (pattern) {
                    0 -> ((x + y) and 1) == 0
                    1 -> (y and 1) == 0
                    2 -> (x % 3) == 0
                    3 -> ((x + y) % 3) == 0
                    4 -> (((y / 2) + (x / 3)) and 1) == 0
                    5 -> ((x * y) % 2 + (x * y) % 3) == 0
                    6 -> ((((x * y) % 2) + ((x * y) % 3)) and 1) == 0
                    7 -> ((((x + y) % 2) + ((x * y) % 3)) and 1) == 0
                    else -> false
                }
                if (invert) {
                    grid[y][x] = !grid[y][x]
                }
            }
        }
    }

    private fun placeFormatInfo(grid: Array<BooleanArray>, size: Int, maskPattern: Int) {
        // Error correction level L = 0b01; 5-bit format data = (01 << 3) | maskPattern
        val data = (0b01 shl 3) or (maskPattern and 0x07)
        var rem = data shl 10
        val poly = 0x537
        for (bit in 14 downTo 10) {
            if (((rem ushr bit) and 1) != 0) {
                rem = rem xor (poly shl (bit - 10))
            }
        }
        val bits = ((data shl 10) or rem) xor 0x5412

        for (i in 0..5) setFormatBit(grid, 8, i, ((bits ushr i) and 1) != 0)
        setFormatBit(grid, 8, 7, ((bits ushr 6) and 1) != 0)
        setFormatBit(grid, 8, 8, ((bits ushr 7) and 1) != 0)
        setFormatBit(grid, 7, 8, ((bits ushr 8) and 1) != 0)
        for (i in 9..14) setFormatBit(grid, 14 - i, 8, ((bits ushr i) and 1) != 0)

        for (i in 0..7) setFormatBit(grid, size - 1 - i, 8, ((bits ushr i) and 1) != 0)
        for (i in 8..14) setFormatBit(grid, 8, size - 15 + i, ((bits ushr i) and 1) != 0)
    }

    private fun setFormatBit(grid: Array<BooleanArray>, x: Int, y: Int, dark: Boolean) {
        grid[y][x] = dark
    }

    private fun rsGeneratorPoly(degree: Int): IntArray {
        var result = intArrayOf(1)
        for (i in 0 until degree) {
            val next = IntArray(result.size + 1)
            val root = GF_EXP[i]
            for (j in result.indices) {
                next[j] = next[j] xor result[j]
                next[j + 1] = next[j + 1] xor gfMul(result[j], root)
            }
            result = next
        }
        return result
    }

    private fun rsRemainder(data: ByteArray, gen: IntArray): ByteArray {
        val ecLen = gen.size - 1
        val rem = IntArray(ecLen)
        for (b in data) {
            val factor = (b.toInt() and 0xFF) xor rem[0]
            System.arraycopy(rem, 1, rem, 0, ecLen - 1)
            rem[ecLen - 1] = 0
            for (j in 0 until ecLen) {
                rem[j] = rem[j] xor gfMul(gen[j + 1], factor)
            }
        }
        return ByteArray(ecLen) { rem[it].toByte() }
    }

    private fun gfMul(a: Int, b: Int): Int =
        if (a == 0 || b == 0) 0 else GF_EXP[GF_LOG[a] + GF_LOG[b]]

    private fun scorePenalty(grid: Array<BooleanArray>, size: Int): Int {
        var penalty = 0
        // Rule 1: 5+ consecutive same-color modules
        for (y in 0 until size) {
            var runColor = grid[y][0]
            var runLen = 1
            for (x in 1 until size) {
                if (grid[y][x] == runColor) {
                    runLen++
                } else {
                    if (runLen >= 5) penalty += 3 + (runLen - 5)
                    runColor = grid[y][x]
                    runLen = 1
                }
            }
            if (runLen >= 5) penalty += 3 + (runLen - 5)
        }
        for (x in 0 until size) {
            var runColor = grid[0][x]
            var runLen = 1
            for (y in 1 until size) {
                if (grid[y][x] == runColor) {
                    runLen++
                } else {
                    if (runLen >= 5) penalty += 3 + (runLen - 5)
                    runColor = grid[y][x]
                    runLen = 1
                }
            }
            if (runLen >= 5) penalty += 3 + (runLen - 5)
        }
        // Rule 2: 2x2 blocks
        for (y in 0 until size - 1) {
            for (x in 0 until size - 1) {
                val c = grid[y][x]
                if (grid[y][x + 1] == c && grid[y + 1][x] == c && grid[y + 1][x + 1] == c) {
                    penalty += 3
                }
            }
        }
        // Rule 4: balance of dark modules
        var darkCount = 0
        for (y in 0 until size) for (x in 0 until size) if (grid[y][x]) darkCount++
        val pct = (darkCount * 100) / (size * size)
        penalty += (kotlin.math.abs(pct - 50) / 5) * 10
        return penalty
    }

    private class BitWriter {
        private val bytes = ByteArrayOutputStream()
        private var currentByte = 0
        private var bitsInCurrent = 0
        var bitLength = 0
            private set

        fun appendBits(value: Int, count: Int) {
            for (i in count - 1 downTo 0) {
                currentByte = (currentByte shl 1) or ((value ushr i) and 1)
                bitsInCurrent++
                bitLength++
                if (bitsInCurrent == 8) {
                    bytes.write(currentByte)
                    currentByte = 0
                    bitsInCurrent = 0
                }
            }
        }

        fun toByteArray(): ByteArray {
            if (bitsInCurrent > 0) {
                bytes.write(currentByte shl (8 - bitsInCurrent))
                currentByte = 0
                bitsInCurrent = 0
            }
            return bytes.toByteArray()
        }
    }
}
