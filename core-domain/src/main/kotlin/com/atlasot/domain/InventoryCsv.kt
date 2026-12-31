package com.atlasot.domain

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.nio.ByteBuffer
import java.security.MessageDigest

/** The UTF-8 original (including any BOM) is retained; mappings never edit source cells. */
class InventoryCsv private constructor(
    val original: String,
    val hash: Sha256,
    val headers: List<String>,
    val rows: List<List<String>>,
) {
    fun suggestedMapping(): Map<String, String> = headers.associateWith { header ->
        val name = header.trim().lowercase().replace(' ', '_').removePrefix("expected_")
        when (name) {
            "source_record_id", "asset_id" -> "id"
            "name", "asset_name" -> "asset_tag"
            "ipv4", "ip_address" -> "ip"
            "mac_address" -> "mac"
            "process_role", "asset_type" -> "role"
            "process_area" -> "location"
            "scope" -> "scope_status"
            else -> name.takeIf { it in fields }.orEmpty()
        }
    }.filterValues { it.isNotEmpty() }

    fun expected(caseId: CaseId, mapping: Map<String, String>): List<ExpectedRecord> {
        require(mapping.keys.all { it in headers } && mapping.values.all { it in fields }) { "Unknown column mapping" }
        require(mapping.values.distinct().size == mapping.size) { "Map each field only once" }
        require("scope_status" in mapping.values) { "Map scope_status to an explicit in_scope or excluded column" }
        val ids = mutableSetOf<String>()
        return rows.mapIndexed { index, cells ->
            val row = index + 2
            val declared = headers.zip(cells).toMap()
            val normalized = mapping.entries.associate { (name, key) -> key to declared.getValue(name).trim() }
                .filterValues { it.isNotBlank() }.toMutableMap()
            require(normalized["scope_status"]?.lowercase() in setOf("in_scope", "excluded")) {
                "Row $row: scope must be in_scope or excluded"
            }
            normalized["scope_status"] = normalized.getValue("scope_status").lowercase()
            require(normalized.keys.any { it in identifiers }) { "Row $row: supply a name or identifier" }
            normalize(normalized, row)
            val id = normalized["id"] ?: "source-row-$row"
            require(ids.add(id)) { "Row $row: duplicate asset ID" }
            ExpectedRecord(ExpectedRecordId(id), caseId, ArtifactId(hash.value), row.toLong(),
                Sha256.digest(CanonicalText.encode(cells)), declared, normalized.toMap())
        }
    }

    companion object {
        val fields = listOf("id", "asset_tag", "role", "vendor", "model", "serial", "ip",
            "mac", "hostname", "location", "notes", "scope_status")
        private val identifiers = setOf("id", "asset_tag", "serial", "ip", "mac", "hostname")
        private const val LIMIT = 256 * 1024

        internal fun normalize(fields: MutableMap<String, String>, row: Int) {
            fields["ip"]?.let { ip ->
                require(ip.all { it in '0'..'9' || it == '.' } && runCatching { IPv4Cidr.parseAddress(ip) }.isSuccess) {
                    "Row $row: invalid IPv4 address"
                }
            }
            fields["mac"]?.let {
                val mac = it.lowercase().replace('-', ':')
                require(Regex("[0-9a-f]{2}(:[0-9a-f]{2}){5}").matches(mac)) { "Row $row: invalid MAC address" }
                fields["mac"] = mac
            }
            fields["hostname"]?.let { fields["hostname"] = it.lowercase() }
        }

        fun read(input: InputStream): InventoryCsv {
            val digest = MessageDigest.getInstance("SHA-256")
            val buffer = ByteArray(8192)
            val bytes = ByteArrayOutputStream()
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                require(count > 0 && bytes.size() + count <= LIMIT) { "CSV is unreadable or exceeds 256 KiB" }
                digest.update(buffer, 0, count)
                bytes.write(buffer, 0, count)
            }
            val text = Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes.toByteArray())).toString()
            val records = parse(text.removePrefix("\uFEFF"))
            require(records.size >= 2) { "A header and at least one data row are required" }
            val headers = records.first()
            require(headers.all { it.isNotBlank() && it.length <= 80 && '\n' !in it && '\r' !in it } &&
                headers.map { it.trim().lowercase() }.distinct().size == headers.size) { "Use unique, nonempty column names" }
            records.drop(1).forEachIndexed { i, row ->
                require(row.size == headers.size) { "Row ${i + 2}: expected ${headers.size} columns" }
            }
            return InventoryCsv(text, Sha256(digest.digest().joinToString("") { "%02x".format(it.toInt() and 255) }),
                headers, records.drop(1))
        }

        private fun parse(text: String): List<List<String>> {
            val rows = mutableListOf<List<String>>()
            var row = mutableListOf<String>()
            val cell = StringBuilder()
            var quoted = false
            var closed = false
            fun finishCell() {
                require(row.size < 32) { "Row ${rows.size + 1}: limit is 32 columns" }
                row.add(cell.toString())
                cell.clear()
                closed = false
            }
            fun finishRow() {
                finishCell()
                require(rows.size < 65) { "Limit is 64 data rows" }
                rows.add(row)
                row = mutableListOf()
            }
            var i = 0
            while (i < text.length) {
                val ch = text[i++]
                require(ch != '\u0000') { "Row ${rows.size + 1}: invalid character" }
                when {
                    quoted && ch != '"' -> cell.append(ch)
                    quoted && text.getOrNull(i) == '"' -> { cell.append('"'); i++ }
                    quoted -> { quoted = false; closed = true }
                    ch == ',' -> finishCell()
                    ch == '\r' || ch == '\n' -> {
                        if (ch == '\r' && text.getOrNull(i) == '\n') i++
                        finishRow()
                    }
                    ch == '"' && cell.isEmpty() && !closed -> quoted = true
                    closed || ch == '"' -> error("Row ${rows.size + 1}: misplaced quote")
                    else -> cell.append(ch)
                }
                require(cell.length <= 2048) { "Row ${rows.size + 1}: field exceeds 2048 characters" }
            }
            require(!quoted) { "Row ${rows.size + 1}: unfinished quoted field" }
            if (row.isNotEmpty() || cell.isNotEmpty() || closed) finishRow()
            return rows
        }
    }
}
