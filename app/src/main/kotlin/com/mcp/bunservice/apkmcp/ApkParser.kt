package com.mcp.bunservice.apkmcp

import java.nio.ByteBuffer
import java.nio.ByteOrder

class DexParser(val dexBytes: ByteArray) {

    data class Header(
        val stringIdsSize: Int, val stringIdsOff: Int,
        val typeIdsSize: Int, val typeIdsOff: Int,
        val protoIdsSize: Int, val protoIdsOff: Int,
        val fieldIdsSize: Int, val fieldIdsOff: Int,
        val methodIdsSize: Int, val methodIdsOff: Int,
        val classDefsSize: Int, val classDefsOff: Int,
    )

    data class ClassDef(
        val classIdx: Int, val descriptor: String, val accessFlags: Int,
        val superclassIdx: Int, val interfacesOff: Int,
        val sourceFileIdx: Int, val annotationsOff: Int,
        val classDataOff: Int, val staticValuesOff: Int,
    )

    data class EncodedField(val fieldIdx: Int, val accessFlags: Int, val name: String = "", val type: String = "")
    data class EncodedMethod(val methodIdx: Int, val accessFlags: Int, val codeOff: Int, val name: String = "", val prototype: String = "")
    data class ClassData(val staticFields: List<EncodedField>, val instanceFields: List<EncodedField>,
                         val directMethods: List<EncodedMethod>, val virtualMethods: List<EncodedMethod>)
    data class MethodRef(val methodIdx: Int, val callerClass: String, val callerMethod: String, val accessFlags: Int)
    data class FieldRef(val fieldIdx: Int, val callerClass: String, val callerMethod: String)

    private val buf = ByteBuffer.wrap(dexBytes).order(ByteOrder.LITTLE_ENDIAN)
    val header: Header by lazy { parseHeader() }

    private fun parseHeader(): Header {
        buf.position(0x38)
        return Header(buf.getInt(), buf.getInt(), buf.getInt(), buf.getInt(),
            buf.getInt(), buf.getInt(), buf.getInt(), buf.getInt(),
            buf.getInt(), buf.getInt(), buf.getInt(), buf.getInt())
    }

    fun getString(idx: Int): String {
        if (idx < 0 || idx >= header.stringIdsSize) return "<invalid:$idx>"
        val off = buf.getInt(header.stringIdsOff + idx * 4)
        val len = readUleb128(off)
        val strOff = off + len.second
        var end = strOff
        while (end < dexBytes.size && dexBytes[end] != 0.toByte()) end++
        return dexBytes.decodeToString(strOff, end)
    }

    fun getTypeDescriptor(typeIdx: Int): String {
        if (typeIdx < 0 || typeIdx >= header.typeIdsSize) return "<invalid:$typeIdx>"
        return getString(buf.getInt(header.typeIdsOff + typeIdx * 4))
    }

    fun getClasses(): List<ClassDef> {
        val h = header; val list = mutableListOf<ClassDef>()
        for (i in 0 until h.classDefsSize) {
            val off = h.classDefsOff + i * 0x20
            if (off + 32 > dexBytes.size) break
            list.add(ClassDef(buf.getInt(off), getTypeDescriptor(buf.getInt(off)), buf.getInt(off + 4),
                buf.getInt(off + 8), buf.getInt(off + 12), buf.getInt(off + 16),
                buf.getInt(off + 20), buf.getInt(off + 24), buf.getInt(off + 28)))
        }
        return list
    }

    fun getClassData(classDataOff: Int): ClassData? {
        if (classDataOff <= 0 || classDataOff >= dexBytes.size) return null
        buf.position(classDataOff)
        val sfs = readUleb128AtCursor(); val ifs = readUleb128AtCursor()
        val dms = readUleb128AtCursor(); val vms = readUleb128AtCursor()
        val sf = mutableListOf<EncodedField>(); var idx = 0
        repeat(sfs) { idx += readUleb128AtCursor(); val af = readUleb128AtCursor(); sf.add(EncodedField(idx, af, getFieldName(idx), getFieldType(idx))) }
        val inf = mutableListOf<EncodedField>(); idx = 0
        repeat(ifs) { idx += readUleb128AtCursor(); val af = readUleb128AtCursor(); inf.add(EncodedField(idx, af, getFieldName(idx), getFieldType(idx))) }
        val dm = mutableListOf<EncodedMethod>(); idx = 0
        repeat(dms) { idx += readUleb128AtCursor(); val af = readUleb128AtCursor(); val co = readUleb128AtCursor(); dm.add(EncodedMethod(idx, af, co, getMethodName(idx), getMethodProto(idx))) }
        val vm = mutableListOf<EncodedMethod>(); idx = 0
        repeat(vms) { idx += readUleb128AtCursor(); val af = readUleb128AtCursor(); val co = readUleb128AtCursor(); vm.add(EncodedMethod(idx, af, co, getMethodName(idx), getMethodProto(idx))) }
        return ClassData(sf, inf, dm, vm)
    }

    fun getFieldName(fieldIdx: Int): String {
        if (fieldIdx < 0 || fieldIdx >= header.fieldIdsSize) return "<unknown>"
        return getString(buf.getInt(header.fieldIdsOff + fieldIdx * 8 + 4))
    }
    fun getFieldType(fieldIdx: Int): String {
        if (fieldIdx < 0 || fieldIdx >= header.fieldIdsSize) return "<unknown>"
        return getTypeDescriptor(buf.getShort(header.fieldIdsOff + fieldIdx * 8 + 2).toInt() and 0xFFFF)
    }
    fun getMethodName(methodIdx: Int): String {
        if (methodIdx < 0 || methodIdx >= header.methodIdsSize) return "<unknown>"
        return getString(buf.getInt(header.methodIdsOff + methodIdx * 8 + 4))
    }
    fun getMethodProto(methodIdx: Int): String {
        if (methodIdx < 0 || methodIdx >= header.methodIdsSize) return "<unknown>"
        val protoIdx = buf.getShort(header.methodIdsOff + methodIdx * 8 + 2).toInt() and 0xFFFF
        if (protoIdx < 0 || protoIdx >= header.protoIdsSize) return "<unknown>"
        val po = header.protoIdsOff + protoIdx * 12
        val rt = getTypeDescriptor(buf.getInt(po + 4))
        val paramsOff = buf.getInt(po + 8)
        val params = mutableListOf<String>()
        if (paramsOff > 0) {
            buf.position(paramsOff); val sz = readUleb128AtCursor()
            repeat(sz) { params.add(getTypeDescriptor(readUleb128AtCursor())) }
        }
        return "(${params.joinToString("")})$rt"
    }

    fun searchStrings(keyword: String, caseSensitive: Boolean = false): List<Pair<Int, String>> {
        val results = mutableListOf<Pair<Int, String>>()
        val h = header; val kw = if (caseSensitive) keyword else keyword.lowercase()
        for (i in 0 until h.stringIdsSize) {
            val off = buf.getInt(h.stringIdsOff + i * 4); val s = readUtf8Raw(off)
            if (s.isNotEmpty()) {
                val match = if (caseSensitive) s.contains(kw) else s.lowercase().contains(kw)
                if (match) results.add(i to s)
            }
        }
        return results
    }

    fun searchMethods(keyword: String): List<Triple<String, String, String>> {
        val results = mutableListOf<Triple<String, String, String>>()
        val h = header; val kw = keyword.lowercase()
        for (i in 0 until h.methodIdsSize) {
            val off = h.methodIdsOff + i * 8
            val classIdx = buf.getShort(off).toInt() and 0xFFFF
            val name = getString(buf.getInt(off + 4))
            if (name.lowercase().contains(kw)) results.add(Triple(getTypeDescriptor(classIdx), name, getMethodProto(i)))
        }
        return results
    }

    fun findMethodReferences(methodIdx: Int): List<MethodRef> {
        val refs = mutableListOf<MethodRef>(); val h = header
        for (ci in 0 until h.classDefsSize) {
            val off = h.classDefsOff + ci * 0x20; val classDataOff = buf.getInt(off + 24)
            if (classDataOff <= 0) continue
            val cd = getClassData(classDataOff) ?: continue
            for (m in cd.directMethods + cd.virtualMethods) {
                if (m.codeOff <= 0) continue
                scanMethodCalls(m.codeOff + 16) { refIdx ->
                    if (refIdx == methodIdx) {
                        val cc = getTypeDescriptor(buf.getShort(h.methodIdsOff + m.methodIdx * 8).toInt() and 0xFFFF)
                        refs.add(MethodRef(methodIdx, cc, getMethodName(m.methodIdx), m.accessFlags))
                    }
                }
            }
        }
        return refs
    }

    fun findFieldReferences(fieldIdx: Int): List<FieldRef> {
        val refs = mutableListOf<FieldRef>(); val h = header
        for (ci in 0 until h.classDefsSize) {
            val off = h.classDefsOff + ci * 0x20; val classDataOff = buf.getInt(off + 24)
            if (classDataOff <= 0) continue
            val cd = getClassData(classDataOff) ?: continue
            for (m in cd.directMethods + cd.virtualMethods) {
                if (m.codeOff <= 0) continue
                scanFieldReferences(m.codeOff + 16) { refIdx ->
                    if (refIdx == fieldIdx) {
                        val cc = getTypeDescriptor(buf.getShort(h.methodIdsOff + m.methodIdx * 8).toInt() and 0xFFFF)
                        refs.add(FieldRef(fieldIdx, cc, getMethodName(m.methodIdx)))
                    }
                }
            }
        }
        return refs
    }

    private fun scanMethodCalls(startOff: Int, onCall: (Int) -> Unit) {
        var pos = startOff
        while (pos < dexBytes.size - 2) {
            val op = dexBytes[pos].toInt() and 0xFF
            when (op) {
                in 0x6e..0x72, in 0x74..0x78, 0x7b, 0x7c, 0x7d, 0x7e, 0x7f -> {
                    onCall((dexBytes[pos+1].toInt() and 0xFF) or ((dexBytes[pos+2].toInt() and 0xFF) shl 8) or ((dexBytes[pos+3].toInt() and 0xFF) shl 16)); pos += 4
                }
                0x00, 0x0e -> break
                else -> { pos += instLen(op) }
            }
        }
    }

    private fun scanFieldReferences(startOff: Int, onRef: (Int) -> Unit) {
        var pos = startOff
        while (pos < dexBytes.size - 2) {
            val op = dexBytes[pos].toInt() and 0xFF
            when (op) {
                0x52, 0x54, 0x56, 0x58, 0x5a, 0x5c, 0x5e, 0x60, 0x62, 0x64 -> {
                    onRef((dexBytes[pos+1].toInt() and 0xFF) or ((dexBytes[pos+2].toInt() and 0xFF) shl 8) or ((dexBytes[pos+3].toInt() and 0xFF) shl 16)); pos += 4
                }
                0x00, 0x0e -> break
                else -> pos += instLen(op)
            }
        }
    }

    private fun instLen(op: Int): Int = when (op) {
        in 0x00..0x51 -> 2; in 0x52..0x6d -> 4; in 0x6e..0x7a -> 4
        in 0x7b..0xda -> 4; in 0xdb..0xff -> 2; else -> 2
    }

    private fun readUtf8Raw(off: Int): String {
        if (off >= dexBytes.size - 1) return ""
        val len = readUleb128(off); val strOff = off + len.second
        if (strOff >= dexBytes.size) return ""
        var end = strOff; while (end < dexBytes.size && dexBytes[end] != 0.toByte()) end++
        return dexBytes.decodeToString(strOff, end)
    }

    private fun readUleb128(start: Int): Pair<Int, Int> {
        var value = 0; var shift = 0; var pos = start
        while (pos < dexBytes.size) {
            val b = dexBytes[pos].toInt() and 0xFF
            value += (b and 0x7F) shl shift; shift += 7; pos++
            if (b and 0x80 == 0) break
        }
        return value to (pos - start)
    }

    private fun readUleb128AtCursor(): Int {
        var value = 0; var shift = 0
        while (buf.position() < dexBytes.size) {
            val b = buf.get().toInt() and 0xFF
            value += (b and 0x7F) shl shift; shift += 7
            if (b and 0x80 == 0) break
        }
        return value
    }
}

class AxmlParser(val data: ByteArray) {
    private val buf = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)

    data class AxmlAttribute(val name: String, val value: String, val namespace: String = "")
    data class AxmlTag(val name: String, val attributes: List<AxmlAttribute> = emptyList(), val depth: Int = 0)

    fun extractText(): String {
        val sb = StringBuilder()
        try {
            val pool = parseStringPool()
            buf.position(8)
            while (buf.remaining() >= 8) {
                val ct = buf.getShort().toInt() and 0xFFFF
                buf.getShort(); val cs = buf.getInt(); val start = buf.position() - 8
                when (ct) {
                    0x0102 -> {
                        buf.position(start + 8); buf.getInt(); buf.getInt()
                        buf.getInt(); val nameIdx = buf.getInt()
                        buf.getShort(); buf.getShort() // attrStart, attrSize
                        val attrCount = buf.getShort().toInt() and 0xFFFF
                        val tagName = if (nameIdx in pool.indices) pool[nameIdx] else "?$nameIdx"
                        val attrSb = StringBuilder()
                        buf.position(start + 36)
                        for (i in 0 until attrCount) {
                            if (buf.remaining() < 20) break
                            buf.getInt(); val nameIdxAttr = buf.getInt(); val rawValueIdx = buf.getInt()
                            buf.getShort(); buf.get(); val tvType = buf.get().toInt() and 0xFF; val tvData = buf.getInt()
                            val an = if (nameIdxAttr in pool.indices) pool[nameIdxAttr] else "?$nameIdxAttr"
                            val av = if (rawValueIdx in pool.indices && rawValueIdx >= 0) pool[rawValueIdx]
                            else when (tvType) { 0x10 -> "0x${tvData.toString(16)}"; 0x11 -> tvData.toString(); else -> "" }
                            if (av.isNotEmpty()) { if (attrSb.isNotEmpty()) attrSb.append(' '); attrSb.append("$an=\"$av\"") }
                        }
                        sb.appendLine("<$tagName $attrSb>")
                    }
                    0x0103 -> { buf.position(start + 8); buf.getInt(); val ni = buf.getInt()
                        sb.appendLine("</${if (ni in pool.indices) pool[ni] else "?$ni"}>") }
                }
                buf.position(start + cs); if (buf.remaining() < 8) break
            }
        } catch (_: Exception) { }
        return sb.toString()
    }

    fun parseManifest(): ManifestData {
        val pool = parseStringPool(); val tags = mutableListOf<AxmlTag>(); var depth = 0
        buf.position(8)
        while (buf.remaining() >= 8) {
            val ct = buf.getShort().toInt() and 0xFFFF; buf.getShort(); val cs = buf.getInt(); val start = buf.position() - 8
            when (ct) {
                0x0102 -> {
                    buf.position(start + 8); buf.getInt(); buf.getInt()
                    buf.getInt(); val nameIdx = buf.getInt()
                    val attrStart = buf.getShort().toInt() and 0xFFFF
                    val attrSize = buf.getShort().toInt() and 0xFFFF
                    val attrCount = buf.getShort().toInt() and 0xFFFF
                    val tagName = if (nameIdx in pool.indices) pool[nameIdx] else "?$nameIdx"
                    val attrs = mutableListOf<AxmlAttribute>()
                    buf.position(start + 36)
                    for (i in 0 until attrCount) {
                        if (buf.remaining() < 20) break
                        val nsIdxAttr = buf.getInt(); val nameIdxAttr = buf.getInt(); val rawValueIdx = buf.getInt()
                        buf.getShort(); buf.get(); val tvType = buf.get().toInt() and 0xFF; val tvData = buf.getInt()
                        val an = if (nameIdxAttr in pool.indices) pool[nameIdxAttr] else "?$nameIdxAttr"
                        val ns = if (nsIdxAttr in pool.indices) pool[nsIdxAttr] else ""
                        val av = if (rawValueIdx in pool.indices && rawValueIdx >= 0) pool[rawValueIdx]
                        else when (tvType) { 0x10 -> "0x${tvData.toString(16)}"; 0x11 -> tvData.toString(); 0x03 -> tvData.toString(); 0x01 -> "0x${tvData.toString(16)}"; else -> "" }
                        attrs.add(AxmlAttribute(an, av, ns))
                    }
                    tags.add(AxmlTag(tagName, attrs, depth)); depth++
                }
                0x0103 -> depth--
            }
            buf.position(start + cs); if (buf.remaining() < 8) break
        }
        return ManifestData(tags, pool)
    }

    data class ManifestData(val tags: List<AxmlTag>, val stringPool: List<String>) {
        fun attr(tagName: String, attrName: String): String? =
            tags.find { it.name == tagName }?.attributes?.find { it.name == attrName || it.name.endsWith(":$attrName") }?.value
        fun tagsByName(name: String): List<AxmlTag> = tags.filter { it.name == name }
        fun attrsAll(attrName: String): List<String> =
            tags.flatMap { it.attributes.filter { a -> a.name == attrName || a.name.endsWith(":$attrName") }.map { it.value } }
    }

    private fun parseStringPool(): List<String> {
        buf.position(8)
        while (buf.remaining() >= 8) {
            val ct = buf.getShort().toInt() and 0xFFFF; buf.getShort(); val cs = buf.getInt(); val start = buf.position() - 8
            if (ct == 0x0001) {
                buf.position(start + 8)
                val sc = buf.getInt(); buf.getInt(); val fl = buf.getInt()
                val spOff = buf.getInt(); buf.getInt()
                val offs = IntArray(sc) { buf.getInt() }
                val isUtf8 = (fl and 0x100) != 0
                return List(sc) { i ->
                    val so = start + spOff + offs[i]
                    if (isUtf8) readUtf8Str(so) else readUtf16Str(so)
                }
            }
            buf.position(start + cs); if (buf.remaining() < 8) break
        }
        return emptyList()
    }

    private fun readUtf8Str(off: Int): String {
        var pos = off; val len = readUleb128At(pos); pos += len.second
        if (len.first == 0) return ""
        val encLen = readUleb128At(pos); pos += encLen.second
        var end = pos; while (end < data.size && data[end] != 0.toByte()) end++
        return data.decodeToString(pos, end)
    }

    private fun readUtf16Str(off: Int): String {
        if (off + 2 > data.size) return ""
        val len = (data[off].toInt() and 0xFF) or ((data[off+1].toInt() and 0xFF) shl 8)
        if (len == 0) return ""
        val sb = StringBuilder()
        for (i in 0 until len) {
            val p = off + 2 + i * 2; if (p + 1 >= data.size) break
            val c = ((data[p].toInt() and 0xFF) or ((data[p+1].toInt() and 0xFF) shl 8)).toChar()
            if (c != '\u0000') sb.append(c)
        }
        return sb.toString()
    }

    private fun readUleb128At(start: Int): Pair<Int, Int> {
        var value = 0; var shift = 0; var pos = start
        while (pos < data.size) {
            val b = data[pos].toInt() and 0xFF
            value += (b and 0x7F) shl shift; shift += 7; pos++
            if (b and 0x80 == 0) break
        }
        return value to (pos - start)
    }
}

class ArscParser(val data: ByteArray) {
    data class ResourceEntry(val resourceId: Int, val name: String, val value: String, val dataType: Int = 0, val dataValue: Int = 0)
    private val buf = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)

    fun extractEntries(): List<ResourceEntry> {
        val entries = mutableListOf<ResourceEntry>()
        try {
            buf.position(12); val pkgCount = buf.getInt()
            for (pkg in 0 until pkgCount) {
                if (buf.remaining() < 12) break
                val pkgPos = buf.position()
                val pkgCt = buf.getShort().toInt() and 0xFFFF
                val pkgCs = buf.getInt(); val pkgId = buf.getInt()
                buf.position(buf.position() + 256 + 24)
                buf.position(pkgPos + pkgCs)
                while (buf.remaining() >= 8) {
                    val ct = buf.getShort().toInt() and 0xFFFF; val cs = buf.getInt(); val cp = buf.position() - 6
                    if (ct == 0x0202) {
                        val typeId = buf.get().toInt() and 0xFF; val ec = buf.getShort().toInt() and 0xFFFF
                        val es = buf.getInt(); buf.getInt()
                        val eo = IntArray(ec) { buf.getInt() }
                        for (i in 0 until ec) {
                            if (eo[i] == -1) continue
                            buf.position(cp + es + eo[i]); buf.getShort(); buf.getShort(); buf.getInt()
                            val rid = (pkgId shl 24) or (typeId shl 16) or i
                            val name = "0x${rid.toString(16).padStart(8, '0')}"
                            if (buf.remaining() >= 8) {
                                buf.getShort(); buf.get(); val dt = buf.get().toInt() and 0xFF; val dv = buf.getInt()
                                val value = when (dt) { 0x03 -> dv.toString(); 0x10 -> "0x${dv.toString(16)}"; 0x11 -> dv.toString(); 0x01 -> "0x${dv.toString(16)}"; else -> "<type:$dt>" }
                                entries.add(ResourceEntry(rid, name, value, dt, dv))
                            }
                        }
                    }
                    buf.position(cp + cs); if (buf.remaining() < 8) break
                }
            }
        } catch (_: Exception) { }
        return entries
    }
}