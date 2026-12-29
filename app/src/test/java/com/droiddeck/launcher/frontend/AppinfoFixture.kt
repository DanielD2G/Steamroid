package com.droiddeck.launcher.frontend

import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

object AppinfoFixture {
    fun writeAppinfo(file: File, appId: Int) {
        val strings = listOf("appinfo", "common", "name", "depots", "228986", "depotfromapp", "228990", "1001", "maxsize")
        fun key(s: String) = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(strings.indexOf(s)).array()
        val kv = ByteArrayOutputStream().apply {
            fun map(k: String) { write(0x00); write(key(k)) }
            fun str(k: String, v: String) { write(0x01); write(key(k)); write(v.toByteArray()); write(0) }
            fun end() = write(0x08)
            map("appinfo"); map("common"); str("name", "Some Game"); end()
            map("depots"); map("228986"); str("depotfromapp", "228980"); end(); map("228990"); str("depotfromapp", "228980"); end()
            map("1001"); str("maxsize", "1"); end(); end(); end(); end()
        }.toByteArray()
        val body = ByteArray(60) + kv
        val table = ByteArrayOutputStream().apply {
            write(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(strings.size).array())
            strings.forEach { write(it.toByteArray()); write(0) }
        }.toByteArray()
        val head = ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN).putInt(0x07564429).putInt(1)
        val entries = ByteBuffer.allocate(8 + body.size + 4).order(ByteOrder.LITTLE_ENDIAN).putInt(appId).putInt(body.size).put(body).putInt(0).array()
        head.putLong(16L + entries.size)
        file.parentFile!!.mkdirs()
        file.writeBytes(head.array() + entries + table)
    }}
