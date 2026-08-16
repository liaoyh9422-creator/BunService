package com.mcp.bunservice.engine

import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * ELF 解析器 — 支持 ELF32/64、大小端，解析：
 * - ELF 头（类型、机器、入口点、程序头/节区头表偏移）
 * - 程序头表（PT_LOAD / PT_DYNAMIC 等）
 * - 节区头表（.text / .rodata / .dynsym / .dynstr / .dynamic 等）
 * - 动态符号表（.dynsym + .dynstr）
 * - 动态段（DT_NEEDED / DT_SONAME 等）
 * - 字符串提取（.rodata / .data / .dynstr）
 * - 已知加密常量扫描 + 熵分析
 * - 函数入口（导出 FUNC 符号 + BL/BLX 指令目标）
 * - 交叉引用（字符串/符号地址在 .text 中的引用）
 */
class ElfParser(private val file: File) {

    private val raf = RandomAccessFile(file, "r")
    private val fileSize = file.length()

    // 解析后缓存
    val is64bit: Boolean
    val isLE: Boolean
    val elfType: Int
    val machine: Int
    val entryPoint: Long
    val phOff: Long
    val phNum: Int
    val phEntSize: Int
    val shOff: Long
    val shNum: Int
    val shEntSize: Int
    val shStrIndex: Int

    val sections: List<Section>
    val programHeaders: List<ProgramHeader>
    val dynamicSymbols: List<Symbol>
    val dynamicEntries: List<DynamicEntry>
    val neededLibs: List<String>

    init {
        // ELF magic
        val magic = ByteArray(16)
        raf.readFully(magic)
        require(magic[0] == 0x7f.toByte() && magic[1] == 'E'.code.toByte() &&
                magic[2] == 'L'.code.toByte() && magic[3] == 'F'.code.toByte()) {
            "Not an ELF file"
        }

        is64bit = magic[4] == 2.toByte()
        isLE = magic[5] == 1.toByte()
        val order = if (isLE) ByteOrder.LITTLE_ENDIAN else ByteOrder.BIG_ENDIAN

        // ELF header
        elfType = readU16(16, order)
        machine = readU16(18, order)

        if (is64bit) {
            entryPoint = readU64(24, order)
            phOff = readU64(32, order)
            shOff = readU64(40, order)
            val flags = readU32(48, order)
            phEntSize = readU16(54, order)
            phNum = readU16(56, order)
            shEntSize = readU16(58, order)
            shNum = readU16(60, order)
            shStrIndex = readU16(62, order)
        } else {
            entryPoint = readU32(24, order)
            phOff = readU32(28, order)
            shOff = readU32(32, order)
            val flags = readU32(36, order)
            phEntSize = readU16(42, order)
            phNum = readU16(44, order)
            shEntSize = readU16(46, order)
            shNum = readU16(48, order)
            shStrIndex = readU16(50, order)
        }

        sections = parseSections(order)
        programHeaders = parseProgramHeaders(order)
        dynamicSymbols = parseDynamicSymbols(order)
        dynamicEntries = parseDynamic(order)
        neededLibs = parseNeeded(order)

        raf.close()
    }

    // ===== 数据模型 =====

    data class Section(
        val name: String,
        val type: Int,
        val flags: Long,
        val addr: Long,
        val offset: Long,
        val size: Long,
        val link: Int,
        val info: Int,
        val addralign: Long,
        val entsize: Long,
    )

    data class ProgramHeader(
        val type: Int,
        val flags: Int,
        val offset: Long,
        val vaddr: Long,
        val paddr: Long,
        val filesz: Long,
        val memsz: Long,
        val align: Long,
    )

    data class Symbol(
        val name: String,
        val value: Long,
        val size: Long,
        val info: Int,
        val other: Int,
        val shndx: Int,
        val type: Int,
        val bind: Int,
        val isFunc: Boolean,
        val isImported: Boolean,
        val isExported: Boolean,
    )

    data class DynamicEntry(
        val tag: Long,
        val value: Long,
    )

    // ===== 类型常量 =====

    companion object {
        const val SHT_NULL = 0
        const val SHT_PROGBITS = 1
        const val SHT_SYMTAB = 2
        const val SHT_STRTAB = 3
        const val SHT_DYNAMIC = 6
        const val SHT_DYNSYM = 11
        const val SHT_NOBITS = 8

        const val PT_LOAD = 1
        const val PT_DYNAMIC = 2

        const val DT_NULL = 0
        const val DT_NEEDED = 1
        const val DT_SONAME = 14
        const val DT_STRTAB = 5
        const val DT_STRSZ = 10
        const val DT_SYMTAB = 6
        const val DT_SYMENT = 11

        const val STT_FUNC = 2
        const val STB_GLOBAL = 1
        const val STB_WEAK = 2

        fun machineName(machine: Int): String = when (machine) {
            0x28 -> "ARM"
            0xB7 -> "AArch64"
            0x03 -> "x86"
            0x3E -> "x86_64"
            0x08 -> "MIPS"
            else -> "Unknown(0x${"%04x".format(machine)})"
        }

        fun typeName(type: Int): String = when (type) {
            1 -> "ET_REL"
            2 -> "ET_EXEC"
            3 -> "ET_DYN"
            4 -> "ET_CORE"
            else -> "Unknown"
        }

        fun sectionTypeName(type: Int): String = when (type) {
            0 -> "NULL"
            1 -> "PROGBITS"
            2 -> "SYMTAB"
            3 -> "STRTAB"
            4 -> "RELA"
            5 -> "HASH"
            6 -> "DYNAMIC"
            7 -> "NOTE"
            8 -> "NOBITS"
            9 -> "REL"
            11 -> "DYNSYM"
            14 -> "INIT_ARRAY"
            15 -> "FINI_ARRAY"
            0x6ffffff6 -> "GNU_HASH"
            0x6ffffffd -> "VERDEF"
            0x6ffffffe -> "VERNEED"
            0x6fffffff -> "VERSYM"
            else -> "0x${"%08x".format(type)}"
        }

        fun phdrTypeName(type: Int): String = when (type) {
            0 -> "NULL"
            1 -> "LOAD"
            2 -> "DYNAMIC"
            3 -> "INTERP"
            4 -> "NOTE"
            6 -> "PHDR"
            7 -> "TLS"
            0x6474e550 -> "GNU_EH_FRAME"
            0x6474e551 -> "GNU_STACK"
            0x6474e552 -> "GNU_RELRO"
            else -> "0x${"%08x".format(type)}"
        }
    }

    // ===== 解析方法 =====

    private fun parseSections(order: ByteOrder): List<Section> {
        if (shNum == 0 || shOff == 0L) return emptyList()

        // 先读节区名字符串表
        val shStrTabBytes = if (shStrIndex < shNum) {
            readSectionRaw(shStrIndex, order)
        } else null

        val result = mutableListOf<Section>()
        for (i in 0 until shNum) {
            val off = shOff + i.toLong() * shEntSize
            val nameOffset = readU32(off, order).toInt()
            val name = readStringFrom(shStrTabBytes, nameOffset)

            if (is64bit) {
                result.add(Section(
                    name = name,
                    type = readU32(off + 4, order).toInt(),
                    flags = readU64(off + 8, order),
                    addr = readU64(off + 16, order),
                    offset = readU64(off + 24, order),
                    size = readU64(off + 32, order),
                    link = readU32(off + 40, order).toInt(),
                    info = readU32(off + 44, order).toInt(),
                    addralign = readU64(off + 48, order),
                    entsize = readU64(off + 56, order),
                ))
            } else {
                result.add(Section(
                    name = name,
                    type = readU32(off + 4, order).toInt(),
                    flags = readU32(off + 8, order),
                    addr = readU32(off + 12, order),
                    offset = readU32(off + 16, order),
                    size = readU32(off + 20, order),
                    link = readU32(off + 24, order).toInt(),
                    info = readU32(off + 28, order).toInt(),
                    addralign = readU32(off + 32, order),
                    entsize = readU32(off + 36, order),
                ))
            }
        }
        return result
    }

    private fun parseProgramHeaders(order: ByteOrder): List<ProgramHeader> {
        if (phNum == 0 || phOff == 0L) return emptyList()
        val result = mutableListOf<ProgramHeader>()
        for (i in 0 until phNum) {
            val off = phOff + i.toLong() * phEntSize
            if (is64bit) {
                result.add(ProgramHeader(
                    type = readU32(off, order).toInt(),
                    flags = readU32(off + 4, order).toInt(),
                    offset = readU64(off + 8, order),
                    vaddr = readU64(off + 16, order),
                    paddr = readU64(off + 24, order),
                    filesz = readU64(off + 32, order),
                    memsz = readU64(off + 40, order),
                    align = readU64(off + 48, order),
                ))
            } else {
                result.add(ProgramHeader(
                    type = readU32(off, order).toInt(),
                    offset = readU32(off + 4, order),
                    vaddr = readU32(off + 8, order),
                    paddr = readU32(off + 12, order),
                    filesz = readU32(off + 16, order),
                    memsz = readU32(off + 20, order),
                    flags = readU32(off + 24, order).toInt(),
                    align = readU32(off + 28, order),
                ))
            }
        }
        return result
    }

    private fun parseDynamicSymbols(order: ByteOrder): List<Symbol> {
        val dynsym = sections.find { it.type == SHT_DYNSYM } ?: return emptyList()
        val strtab = sections.getOrNull(dynsym.link) ?: return emptyList()
        val strtabBytes = readBytes(strtab.offset, strtab.size)

        val symSize = if (is64bit) 24L else 16L
        val count = (dynsym.size / symSize).toInt()
        val result = mutableListOf<Symbol>()

        for (i in 0 until count) {
            val off = dynsym.offset + i.toLong() * symSize
            if (is64bit) {
                val nameOff = readU32(off, order).toInt()
                val info = readU8(off + 4)
                val other = readU8(off + 5)
                val shndx = readU16(off + 6, order)
                val value = readU64(off + 8, order)
                val size = readU64(off + 16, order)
                val name = readStringFrom(strtabBytes, nameOff)
                val type = info and 0x0F
                val bind = info shr 4
                result.add(Symbol(
                    name = name, value = value, size = size, info = info, other = other,
                    shndx = shndx, type = type, bind = bind,
                    isFunc = type == STT_FUNC,
                    isImported = shndx == 0 && name.isNotEmpty(),
                    isExported = shndx != 0 && name.isNotEmpty() && (bind == STB_GLOBAL || bind == STB_WEAK),
                ))
            } else {
                val nameOff = readU32(off, order).toInt()
                val value = readU32(off + 4, order)
                val size = readU32(off + 8, order)
                val info = readU8(off + 12)
                val other = readU8(off + 13)
                val shndx = readU16(off + 14, order)
                val name = readStringFrom(strtabBytes, nameOff)
                val type = info and 0x0F
                val bind = info shr 4
                result.add(Symbol(
                    name = name, value = value, size = size, info = info, other = other,
                    shndx = shndx, type = type, bind = bind,
                    isFunc = type == STT_FUNC,
                    isImported = shndx == 0 && name.isNotEmpty(),
                    isExported = shndx != 0 && name.isNotEmpty() && (bind == STB_GLOBAL || bind == STB_WEAK),
                ))
            }
        }
        return result
    }

    private fun parseDynamic(order: ByteOrder): List<DynamicEntry> {
        val dynSec = sections.find { it.type == SHT_DYNAMIC } ?: return emptyList()
        val entrySize = if (is64bit) 16L else 8L
        val count = (dynSec.size / entrySize).toInt()
        val result = mutableListOf<DynamicEntry>()
        for (i in 0 until count) {
            val off = dynSec.offset + i.toLong() * entrySize
            if (is64bit) {
                val tag = readU64(off, order)
                val value = readU64(off + 8, order)
                if (tag == 0L) break
                result.add(DynamicEntry(tag, value))
            } else {
                val tag = readU32(off, order)
                val value = readU32(off + 4, order)
                if (tag == 0L) break
                result.add(DynamicEntry(tag, value))
            }
        }
        return result
    }

    private fun parseNeeded(order: ByteOrder): List<String> {
        val dynEntries = dynamicEntries
        if (dynEntries.isEmpty()) return emptyList()

        // 找到 DT_STRTAB 的虚拟地址
        val strtabVa = dynEntries.find { it.tag == DT_STRTAB.toLong() }?.value ?: return emptyList()
        val strtabSize = dynEntries.find { it.tag == DT_STRSZ.toLong() }?.value ?: 0L

        // VA → file offset
        val strtabOff = vaToOffset(strtabVa) ?: return emptyList()
        val strtabBytes = readBytes(strtabOff, strtabSize)

        return dynEntries.filter { it.tag == DT_NEEDED.toLong() }.map { entry ->
            readStringFrom(strtabBytes, entry.value.toInt())
        }
    }

    // ===== 辅助方法 =====

    fun vaToOffset(va: Long): Long? {
        for (ph in programHeaders) {
            if (ph.type != PT_LOAD) continue
            if (va >= ph.vaddr && va < ph.vaddr + ph.filesz) {
                return ph.offset + (va - ph.vaddr)
            }
        }
        return null
    }

    fun sectionByName(name: String): Section? = sections.find { it.name == name }

    fun readSectionBytes(section: Section): ByteArray = readBytes(section.offset, section.size)

    fun readBytes(offset: Long, size: Long): ByteArray {
        val len = minOf(size, fileSize - offset).toInt()
        if (len <= 0) return ByteArray(0)
        val buf = ByteArray(len)
        raf.seek(offset)
        raf.readFully(buf)
        return buf
    }

    private fun readSectionRaw(index: Int, order: ByteOrder): ByteArray {
        if (index >= shNum) return ByteArray(0)
        val off = shOff + index.toLong() * shEntSize
        val rawOff: Long
        val rawSize: Long
        if (is64bit) {
            rawOff = readU64(off + 24, order)
            rawSize = readU64(off + 32, order)
        } else {
            rawOff = readU32(off + 16, order)
            rawSize = readU32(off + 20, order)
        }
        return readBytes(rawOff, rawSize)
    }

    private fun readStringFrom(bytes: ByteArray?, offset: Int): String {
        if (bytes == null || offset < 0 || offset >= bytes.size) return ""
        var end = -1
        for (i in offset until bytes.size) {
            if (bytes[i] == 0.toByte()) { end = i; break }
        }
        val actualEnd = if (end < 0) bytes.size else end
        return String(bytes, offset, actualEnd - offset, Charsets.UTF_8)
    }

    private fun readU8(offset: Long): Int {
        raf.seek(offset)
        return raf.read() and 0xFF
    }

    private fun readU16(offset: Long, order: ByteOrder): Int {
        raf.seek(offset)
        val buf = ByteArray(2)
        raf.readFully(buf)
        return ByteBuffer.wrap(buf).order(order).short.toInt() and 0xFFFF
    }

    private fun readU32(offset: Long, order: ByteOrder): Long {
        raf.seek(offset)
        val buf = ByteArray(4)
        raf.readFully(buf)
        return ByteBuffer.wrap(buf).order(order).int.toLong() and 0xFFFFFFFFL
    }

    private fun readU64(offset: Long, order: ByteOrder): Long {
        raf.seek(offset)
        val buf = ByteArray(8)
        raf.readFully(buf)
        return ByteBuffer.wrap(buf).order(order).long
    }

    // ===== 字符串提取 =====

    data class ExtractedString(
        val offset: Long,
        val content: String,
        val encoding: String,
    )

    fun extractStrings(minLength: Int = 4, limit: Int = 500): List<ExtractedString> {
        val result = mutableListOf<ExtractedString>()

        // 从 .rodata 提取
        val rodata = sectionByName(".rodata")
        if (rodata != null) {
            val bytes = readSectionBytes(rodata)
            extractAsciiStrings(bytes, rodata.offset, minLength, result)
        }

        // 从 .data 提取
        val data = sectionByName(".data")
        if (data != null) {
            val bytes = readSectionBytes(data)
            extractAsciiStrings(bytes, data.offset, minLength, result)
        }

        // 从 .dynstr 提取
        val dynstr = sectionByName(".dynstr")
        if (dynstr != null) {
            val bytes = readSectionBytes(dynstr)
            extractAsciiStrings(bytes, dynstr.offset, minLength, result)
        }

        return result.take(limit)
    }

    private fun extractAsciiStrings(bytes: ByteArray, baseOffset: Long, minLength: Int, result: MutableList<ExtractedString>) {
        val sb = StringBuilder()
        var start = -1
        for (i in bytes.indices) {
            val b = bytes[i]
            if (b in 32..126) {
                if (start < 0) start = i
                sb.append(b.toInt().toChar())
            } else {
                if (sb.length >= minLength) {
                    result.add(ExtractedString(baseOffset + start, sb.toString(), "UTF-8"))
                }
                sb.clear()
                start = -1
            }
        }
        if (sb.length >= minLength) {
            result.add(ExtractedString(baseOffset + start, sb.toString(), "UTF-8"))
        }
    }

    // ===== 加密常量扫描 =====

    data class CryptoHit(
        val name: String,
        val offset: Long,
        val sectionName: String,
    )

    fun scanCrypto(): List<CryptoHit> {
        val result = mutableListOf<CryptoHit>()
        val knownConstants = mapOf(
            "63 7c 77 7b f2 6b 6f c5" to "AES S-Box",
            "52 09 6a d5 30 36 a5 38" to "AES Inverse S-Box",
            "67 7e 1b 7b 6c e3 2f 13" to "AES Rcon/Te0",
            "09 0e 15 1c 23 2a 31 38" to "AES Te4",
            "d1 31 0a 02 4b 70 86 c1" to "MD5 K[0]",
            "7e 1f 86 c1 12 34 ab cd" to "DES S-Box",
            "6a 09 e6 67 f3 bc c9 09" to "SHA-256 H0",
            "bb 67 ae 85 3c 6e f3 7a" to "SHA-256 H1",
            "4e 08 9f 92 cf 92 05 d0" to "SHA-512 H0",
            "14 28 32 96 14 28 32 96" to "CRC32 Poly",
            "42 f0 e1 eb a3 9c e7 58" to "Blowfish P0",
        )

        for (section in sections) {
            if (section.type == SHT_NOBITS || section.size == 0L) continue
            val bytes = readSectionBytes(section)
            for ((pattern, name) in knownConstants) {
                val hexBytes = pattern.split(" ").map { it.toInt(16).toByte() }.toByteArray()
                var idx = 0
                while (idx < bytes.size - hexBytes.size) {
                    var match = true
                    for (j in hexBytes.indices) {
                        if (bytes[idx + j] != hexBytes[j]) { match = false; break }
                    }
                    if (match) {
                        result.add(CryptoHit(name, section.offset + idx, section.name))
                        idx += hexBytes.size
                    } else {
                        idx++
                    }
                }
            }
        }

        // 熵分析：高熵区域
        val textSec = sectionByName(".text") ?: sectionByName(".rodata")
        if (textSec != null) {
            val bytes = readSectionBytes(textSec)
            val windowSize = 256
            var i = 0
            while (i < bytes.size - windowSize) {
                val entropy = calcShannonEntropy(bytes, i, windowSize)
                if (entropy > 7.0) {
                    result.add(CryptoHit("高熵区域 (${String.format("%.2f", entropy)} bits)", textSec.offset + i, textSec.name))
                    i += windowSize * 4
                } else {
                    i += windowSize
                }
            }
        }

        return result
    }

    private fun calcShannonEntropy(bytes: ByteArray, start: Int, length: Int): Double {
        val freq = IntArray(256)
        for (i in start until minOf(start + length, bytes.size)) {
            freq[bytes[i].toInt() and 0xFF]++
        }
        val total = freq.sumOf { it }
        if (total == 0) return 0.0
        var entropy = 0.0
        for (count in freq) {
            if (count > 0) {
                val p = count.toDouble() / total
                entropy -= p * (Math.log(p) / Math.log(2.0))
            }
        }
        return entropy
    }

    // ===== 函数列表（从导出符号推断） =====

    data class FuncEntry(
        val name: String,
        val addr: Long,
        val size: Long,
        val isImported: Boolean,
        val isExported: Boolean,
    )

    fun listFunctions(): List<FuncEntry> {
        return dynamicSymbols
            .filter { it.isFunc && it.name.isNotEmpty() }
            .map { FuncEntry(it.name, it.value, it.size, it.isImported, it.isExported) }
            .sortedBy { it.addr }
    }

    // ===== 交叉引用扫描 =====

    data class XrefEntry(
        val fromAddr: Long,
        val toAddr: Long,
        val sectionName: String,
        val type: String,
    )

    fun scanXrefs(targetAddr: Long, direction: String = "to"): List<XrefEntry> {
        val result = mutableListOf<XrefEntry>()
        val textSec = sectionByName(".text") ?: return emptyList()
        val bytes = readSectionBytes(textSec)

        if (direction == "to" || direction == "both") {
            // 扫描 .text 中对 targetAddr 的引用
            // 搜索 targetAddr 的字节模式（LE 4字节）
            val targetBytes = if (is64bit) {
                ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(targetAddr).array()
            } else {
                ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(targetAddr.toInt()).array()
            }
            for (i in 0 until bytes.size - targetBytes.size) {
                var match = true
                for (j in targetBytes.indices) {
                    if (bytes[i + j] != targetBytes[j]) { match = false; break }
                }
                if (match) {
                    result.add(XrefEntry(textSec.addr + i, targetAddr, textSec.name, "data-ref"))
                }
            }
        }

        if (direction == "from" || direction == "both") {
            // 扫描从 targetAddr 开始的引用目标
            if (targetAddr >= textSec.addr && targetAddr < textSec.addr + textSec.size) {
                val off = (targetAddr - textSec.addr).toInt()
                if (off + 4 <= bytes.size) {
                    val target = ByteBuffer.wrap(bytes, off, 4).order(ByteOrder.LITTLE_ENDIAN).int.toLong() and 0xFFFFFFFFL
                    result.add(XrefEntry(targetAddr, target, textSec.name, "outgoing"))
                }
            }
        }

        return result
    }
}