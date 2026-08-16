package com.mcp.bunservice.dexmodule

import com.android.apksig.ApkSigner
import com.mcp.bunservice.core.server.McpContent
import com.mcp.bunservice.core.server.McpTool
import com.mcp.bunservice.BunApp
import com.mcp.bunservice.core.server.McpToolResult
import com.mcp.bunservice.engine.ToolEngine
import kotlinx.serialization.json.*
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import java.io.File
import java.math.BigInteger
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.cert.X509Certificate
import java.util.Date

class ApkSignEngine : ToolEngine {
    override val heavy = true
    private val KEY_ALIAS = "bunservice"
    private val KEY_PASS = "bunservice123"
    override val tool = McpTool(
        name = "apk_sign",
        description = "【APK 签名】用内置自动生成的密钥给 APK 做 v1/v2/v3 签名。配合 apk_rebuild 使用，回编后签名即可安装。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {
                put("path", buildJsonObject { put("type", "string"); put("description", "待签名的 APK 文件路径") })
                put("filePath", buildJsonObject { put("type", "string"); put("description", "path 的别名") })
                put("output", buildJsonObject { put("type", "string"); put("description", "输出签名后 APK 路径（可选，默认覆盖原文件）") })
                put("minSdkVersion", buildJsonObject { put("type", "integer"); put("description", "最小 SDK 版本（可选，默认 24）") })
                put("v1Enabled", buildJsonObject { put("type", "boolean"); put("description", "是否启用 v1 签名（默认 true）") })
                put("v2Enabled", buildJsonObject { put("type", "boolean"); put("description", "是否启用 v2 签名（默认 true）") })
                put("v3Enabled", buildJsonObject { put("type", "boolean"); put("description", "是否启用 v3 签名（默认 true）") })
            })
        }
    )
    private fun obtainSigner(): Pair<PrivateKey, X509Certificate> {
        val dir = File(BunApp.instance.filesDir, "keystore").apply { mkdirs() }
        val ksFile = File(dir, "bunservice-sign.jks")
        val ks = KeyStore.getInstance("PKCS12")
        if (ksFile.exists()) {
            ksFile.inputStream().use { ks.load(it, KEY_PASS.toCharArray()) }
            val key = ks.getKey(KEY_ALIAS, KEY_PASS.toCharArray()) as PrivateKey
            val cert = ks.getCertificate(KEY_ALIAS) as X509Certificate
            return key to cert
        }
        val kp = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val now = System.currentTimeMillis()
        val notBefore = Date(now - 24L * 3600 * 1000)
        val notAfter = Date(now + 30L * 365 * 24 * 3600 * 1000)
        val dn = X500Name("CN=BunService, O=BunService, C=CN")
        val builder = JcaX509v3CertificateBuilder(dn, BigInteger.valueOf(now), notBefore, notAfter, dn, kp.public)
        val signer = JcaContentSignerBuilder("SHA256withRSA").build(kp.private)
        val cert = JcaX509CertificateConverter().getCertificate(builder.build(signer))
        ks.load(null, null)
        ks.setKeyEntry(KEY_ALIAS, kp.private, KEY_PASS.toCharArray(), arrayOf(cert))
        ksFile.outputStream().use { ks.store(it, KEY_PASS.toCharArray()) }
        return kp.private to cert
    }
    override suspend fun execute(arguments: JsonObject?): McpToolResult {
        val a = arguments ?: return errorResult("Missing arguments")
        val inputPath = a.get("path")?.jsonPrimitive?.content?.ifBlank { a.get("filePath")?.jsonPrimitive?.content.orEmpty() }.orEmpty()
        if (inputPath.isBlank()) return errorResult("Missing required parameter: path")
        val input = File(inputPath)
        if (!input.isFile) return errorResult("File not found: $inputPath")
        return try {
            val output = a.get("output")?.jsonPrimitive?.content?.let { File(it) } ?: input
            val (key, cert) = obtainSigner()
            val signerConfig = ApkSigner.SignerConfig.Builder("CERT", key, listOf(cert)).build()
            ApkSigner.Builder(listOf(signerConfig))
                .setInputApk(input)
                .setOutputApk(output)
                .setV1SigningEnabled(a.get("v1Enabled")?.jsonPrimitive?.content?.toBoolean() ?: true)
                .setV2SigningEnabled(a.get("v2Enabled")?.jsonPrimitive?.content?.toBoolean() ?: true)
                .setV3SigningEnabled(a.get("v3Enabled")?.jsonPrimitive?.content?.toBoolean() ?: true)
                .setMinSdkVersion(a.get("minSdkVersion")?.jsonPrimitive?.content?.toIntOrNull() ?: 24)
                .build()
                .sign()
            val text = "签名完成！\n输入: ${input.absolutePath}\n输出: ${output.absolutePath}"
            McpToolResult(content = listOf(McpContent(type = "text", text = text)))
        } catch (e: Exception) {
            errorResult("apk_sign error: ${e.message}")
        }
    }
    private fun errorResult(msg: String) = McpToolResult(listOf(McpContent("text", msg)), isError = true)
}
