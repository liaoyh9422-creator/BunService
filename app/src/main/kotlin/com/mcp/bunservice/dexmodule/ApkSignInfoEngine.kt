package com.mcp.bunservice.dexmodule

import com.android.apksig.ApkVerifier
import com.mcp.bunservice.core.server.McpContent
import com.mcp.bunservice.core.server.McpTool
import com.mcp.bunservice.core.server.McpToolResult
import com.mcp.bunservice.engine.ToolEngine
import kotlinx.serialization.json.*
import java.io.File
import java.security.MessageDigest
import java.security.cert.X509Certificate

class ApkSignInfoEngine : ToolEngine {
    override val heavy = false
    override val tool = McpTool(
        name = "apk_sign_info",
        description = "【APK 签名证书查看】读 APK 的签名方案（v1/v2/v3/v4）、签名者证书（主体 CN/O、颁发者、序列号、有效期）、证书指纹（MD5/SHA1/SHA256）。用于校验签名真伪、拿原包指纹比对是否被二次打包。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {
                put("path", buildJsonObject { put("type", "string"); put("description", "APK 文件绝对路径") })
                put("filePath", buildJsonObject { put("type", "string"); put("description", "path 的别名") })
            })
        }
    )
    private fun fingerprint(cert: X509Certificate, algo: String): String =
        MessageDigest.getInstance(algo).digest(cert.encoded).joinToString(":") { "%02X".format(it) }
    override suspend fun execute(arguments: JsonObject?): McpToolResult {
        val a = arguments ?: return errorResult("Missing arguments")
        val inputPath = a.get("path")?.jsonPrimitive?.content?.ifBlank { a.get("filePath")?.jsonPrimitive?.content.orEmpty() }.orEmpty()
        if (inputPath.isBlank()) return errorResult("Missing required parameter: path")
        val input = File(inputPath)
        if (!input.isFile) return errorResult("File not found: $inputPath")
        return try {
            val result = ApkVerifier.Builder(input).build().verify()
            val sb = StringBuilder()
            sb.appendLine("=== APK 签名信息 ===")
            sb.appendLine("文件: ${input.name}")
            sb.appendLine("验证通过: ${result.isVerified}")
            sb.appendLine()
            sb.appendLine("签名方案:")
            sb.appendLine("  v1 (JAR): ${result.isVerifiedUsingV1Scheme}")
            sb.appendLine("  v2 (APK): ${result.isVerifiedUsingV2Scheme}")
            sb.appendLine("  v3 (APK): ${result.isVerifiedUsingV3Scheme}")
            sb.appendLine("  v4 (APK): ${result.isVerifiedUsingV4Scheme}")
            sb.appendLine()
            val signers = result.signerCertificates
            if (signers.isEmpty()) {
                sb.appendLine("（无签名证书）")
            } else {
                signers.forEachIndexed { idx, cert ->
                    sb.appendLine("签名者 ${idx + 1}:")
                    sb.appendLine("  主体: ${cert.subjectX500Principal}")
                    sb.appendLine("  颁发者: ${cert.issuerX500Principal}")
                    sb.appendLine("  序列号: ${cert.serialNumber}")
                    sb.appendLine("  有效期: ${cert.notBefore} ~ ${cert.notAfter}")
                    sb.appendLine("  MD5: ${fingerprint(cert, "MD5")}")
                    sb.appendLine("  SHA1: ${fingerprint(cert, "SHA-1")}")
                    sb.appendLine("  SHA256: ${fingerprint(cert, "SHA-256")}")
                }
            }
            McpToolResult(content = listOf(McpContent(type = "text", text = sb.toString())))
        } catch (e: Exception) {
            errorResult("apk_sign_info error: ${e.message}")
        }
    }
    private fun errorResult(msg: String) = McpToolResult(listOf(McpContent("text", msg)), isError = true)
}
