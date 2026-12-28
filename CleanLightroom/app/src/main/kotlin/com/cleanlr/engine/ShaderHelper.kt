package com.cleanlr.engine

import android.content.Context
import android.opengl.GLES30
import android.util.Log
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.security.MessageDigest

object ShaderHelper {

    private const val TAG = "ShaderHelper"

    fun loadAsset(context: Context, assetPath: String): String {
        return context.assets.open(assetPath).bufferedReader().use { it.readText() }
    }

    /**
     * Creates an OpenGL ES 3.0 shader program with persistent GPU binary disk caching.
     * Skips GLSL compilation on subsequent app launches when driver & source hash match.
     */
    fun createProgram(context: Context, vertPath: String, fragPath: String): Int {
        val vertSource = loadAsset(context, vertPath)
        val fragSource = loadAsset(context, fragPath)

        val cacheFile = resolveBinaryCacheFile(context, vertPath, fragPath, vertSource, fragSource)
        if (cacheFile != null && cacheFile.exists()) {
            val cachedProgram = loadProgramFromBinary(cacheFile)
            if (cachedProgram != 0) {
                return cachedProgram
            }
            cacheFile.delete()
        }

        val program = createProgramFromSource(vertSource, fragSource)
        if (program != 0 && cacheFile != null) {
            saveProgramBinary(program, cacheFile)
        }
        return program
    }

    fun createProgramFromSource(vertSrc: String, fragSrc: String): Int {
        val vertShader = compileShader(GLES30.GL_VERTEX_SHADER, vertSrc)
        val fragShader = compileShader(GLES30.GL_FRAGMENT_SHADER, fragSrc)
        if (vertShader == 0 || fragShader == 0) return 0

        val program = GLES30.glCreateProgram()
        GLES30.glAttachShader(program, vertShader)
        GLES30.glAttachShader(program, fragShader)
        GLES30.glProgramParameteri(program, GLES30.GL_PROGRAM_BINARY_RETRIEVABLE_HINT, GLES30.GL_TRUE)
        GLES30.glLinkProgram(program)

        val linkStatus = IntArray(1)
        GLES30.glGetProgramiv(program, GLES30.GL_LINK_STATUS, linkStatus, 0)
        if (linkStatus[0] == 0) {
            Log.e(TAG, "GL Link error: " + GLES30.glGetProgramInfoLog(program))
            GLES30.glDeleteProgram(program)
            GLES30.glDeleteShader(vertShader)
            GLES30.glDeleteShader(fragShader)
            return 0
        }

        GLES30.glDeleteShader(vertShader)
        GLES30.glDeleteShader(fragShader)
        return program
    }

    private fun resolveBinaryCacheFile(
        context: Context,
        vertPath: String,
        fragPath: String,
        vertSource: String,
        fragSource: String
    ): File? {
        return try {
            val numFormats = IntArray(1)
            GLES30.glGetIntegerv(GLES30.GL_NUM_PROGRAM_BINARY_FORMATS, numFormats, 0)
            if (numFormats[0] <= 0) return null

            val renderer = GLES30.glGetString(GLES30.GL_RENDERER) ?: "unknown"
            val version = GLES30.glGetString(GLES30.GL_VERSION) ?: "unknown"
            val digest = MessageDigest.getInstance("SHA-256")
            digest.update(renderer.toByteArray())
            digest.update(version.toByteArray())
            digest.update(vertPath.toByteArray())
            digest.update(fragPath.toByteArray())
            digest.update(vertSource.toByteArray())
            digest.update(fragSource.toByteArray())
            val key = digest.digest().joinToString("") { "%02x".format(it) }.take(24)
            val dir = File(context.cacheDir, "gl_shader_cache").apply { mkdirs() }
            File(dir, "prog_$key.bin")
        } catch (_: Throwable) {
            null
        }
    }

    private fun loadProgramFromBinary(cacheFile: File): Int {
        return try {
            val format: Int
            val bytes: ByteArray
            DataInputStream(cacheFile.inputStream().buffered()).use { dis ->
                format = dis.readInt()
                val len = dis.readInt()
                if (len <= 0 || len > 8 * 1024 * 1024) return 0
                bytes = ByteArray(len)
                dis.readFully(bytes)
            }
            val program = GLES30.glCreateProgram()
            val buf = ByteBuffer.allocateDirect(bytes.size).apply {
                put(bytes)
                position(0)
            }
            GLES30.glProgramBinary(program, format, buf, bytes.size)
            val linkStatus = IntArray(1)
            GLES30.glGetProgramiv(program, GLES30.GL_LINK_STATUS, linkStatus, 0)
            if (linkStatus[0] == GLES30.GL_TRUE) {
                program
            } else {
                GLES30.glDeleteProgram(program)
                0
            }
        } catch (_: Throwable) {
            0
        }
    }

    private fun saveProgramBinary(program: Int, cacheFile: File) {
        try {
            val binLen = IntArray(1)
            GLES30.glGetProgramiv(program, GLES30.GL_PROGRAM_BINARY_LENGTH, binLen, 0)
            val len = binLen[0]
            if (len <= 0 || len > 8 * 1024 * 1024) return

            val outLen = IntArray(1)
            val outFormat = IntArray(1)
            val buf = ByteBuffer.allocateDirect(len)
            GLES30.glGetProgramBinary(program, len, outLen, 0, outFormat, 0, buf)
            val actualLen = outLen[0]
            if (actualLen <= 0) return

            val bytes = ByteArray(actualLen)
            buf.position(0)
            buf.get(bytes)

            val tmpFile = File(cacheFile.parentFile, "${cacheFile.name}.tmp")
            DataOutputStream(tmpFile.outputStream().buffered()).use { dos ->
                dos.writeInt(outFormat[0])
                dos.writeInt(actualLen)
                dos.write(bytes)
            }
            tmpFile.renameTo(cacheFile)
        } catch (_: Throwable) {
            // Non-fatal: shader still runs normally without disk cache
        }
    }

    private fun compileShader(type: Int, source: String): Int {
        val shader = GLES30.glCreateShader(type)
        GLES30.glShaderSource(shader, source)
        GLES30.glCompileShader(shader)

        val status = IntArray(1)
        GLES30.glGetShaderiv(shader, GLES30.GL_COMPILE_STATUS, status, 0)
        if (status[0] == 0) {
            Log.e(TAG, "GL Compile error ($type): " + GLES30.glGetShaderInfoLog(shader))
            GLES30.glDeleteShader(shader)
            return 0
        }
        return shader
    }
}
