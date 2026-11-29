package com.plantsplat.app.viewer

import android.opengl.GLES30
import android.opengl.GLSurfaceView
import android.util.Log
import com.plantsplat.app.core.SplatModel
import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10

/**
 * OpenGL ES 3.0 renderer for 3D Gaussian splats (EWA splatting, as in the 3DGS papers):
 *  - per-splat data in an RGBA32F texture, 4 texels per splat: (x y z opacity) (c00 c01 c02 c11) (c12 c22 r g) (b 0 0 0);
 *  - one instanced quad per splat, drawn in back-to-front order given by an index buffer (sorted on the CPU);
 *  - the vertex shader projects the 3D covariance to a 2D ellipse (Jacobian of the perspective projection) and
 *    stretches the quad over +-2 "units" of it; the fragment shader evaluates the Gaussian and blends with
 *    premultiplied alpha (ONE, ONE_MINUS_SRC_ALPHA).
 * Shader maths kept in step with the CPU mirror used for checking (see docs/ARCHITECTURE.md, Phase 3).
 * Thread use: setters are called from the UI / sorting threads; GL calls only happen in the GL thread callbacks.
 */
class SplatRenderer(private val onError: (String) -> Unit) : GLSurfaceView.Renderer {

    companion object {
        private const val TAG = "SplatRenderer"
        const val TEX_WIDTH = 1024

        private const val VERTEX_SHADER = """#version 300 es
precision highp float;
precision highp int;
precision highp sampler2D;
uniform sampler2D uData;
uniform mat4 uView;
uniform mat4 uProj;
uniform vec2 uFocal;
uniform vec2 uViewport;
uniform int uTexWidth;
layout(location = 0) in vec2 aCorner;
layout(location = 1) in uint aIndex;
out vec4 vColor;
out vec2 vPos;

vec4 texel(int k) { return texelFetch(uData, ivec2(k % uTexWidth, k / uTexWidth), 0); }

void main() {
    int base = int(aIndex) * 4;
    vec4 t0 = texel(base);
    vec4 t1 = texel(base + 1);
    vec4 t2 = texel(base + 2);
    vec4 t3 = texel(base + 3);
    vec4 cam = uView * vec4(t0.xyz, 1.0);
    vec4 clip = uProj * cam;
    float lim = 1.3 * clip.w;
    if (cam.z > -0.005 || clip.x < -lim || clip.x > lim || clip.y < -lim || clip.y > lim) {
        gl_Position = vec4(0.0, 0.0, 2.0, 1.0);
        return;
    }
    float z = -cam.z;
    mat3 sigma = mat3(t1.x, t1.y, t1.z, t1.y, t1.w, t2.x, t1.z, t2.x, t2.y);
    mat3 w = mat3(uView);
    // d(pixel x, pixel y up) / d(camera x, y, z); columns of the 2x3 Jacobian padded to 3x3
    mat3 j = mat3(uFocal.x / z, 0.0, 0.0,
                  0.0, uFocal.y / z, 0.0,
                  uFocal.x * cam.x / (z * z), uFocal.y * cam.y / (z * z), 0.0);
    mat3 a = j * w;
    mat3 c = a * sigma * transpose(a);
    float cxx = c[0][0] + 0.3;
    float cxy = c[0][1];
    float cyy = c[1][1] + 0.3;
    float mid = 0.5 * (cxx + cyy);
    float rad = length(vec2(0.5 * (cxx - cyy), cxy));
    float l1 = mid + rad;
    float l2 = mid - rad;
    if (l2 <= 0.0) {
        gl_Position = vec4(0.0, 0.0, 2.0, 1.0);
        return;
    }
    vec2 v1 = vec2(cxy, l1 - cxx);
    float n1 = length(v1);
    v1 = n1 > 1e-12 ? v1 / n1 : (cxx >= cyy ? vec2(1.0, 0.0) : vec2(0.0, 1.0));
    vec2 major = min(sqrt(2.0 * l1), 2048.0) * v1;
    vec2 minor = min(sqrt(2.0 * l2), 2048.0) * vec2(-v1.y, v1.x);
    vec2 offsetPx = aCorner.x * major + aCorner.y * minor;
    gl_Position = vec4(clip.xy / clip.w + offsetPx * 2.0 / uViewport, 0.0, 1.0);
    vPos = aCorner;
    vColor = vec4(t2.z, t2.w, t3.x, t0.w);
}
"""

        private const val FRAGMENT_SHADER = """#version 300 es
precision highp float;
in vec4 vColor;
in vec2 vPos;
out vec4 fragColor;
void main() {
    float r2 = dot(vPos, vPos);
    if (r2 > 4.0) discard;
    float alpha = min(0.99, vColor.a * exp(-r2));
    if (alpha < 1.0 / 255.0) discard;
    fragColor = vec4(vColor.rgb * alpha, alpha);
}
"""

        /** Packs a model into the texture layout above (4 texels = 16 floats per splat). */
        fun pack(m: SplatModel, texWidth: Int = TEX_WIDTH): Pair<FloatArray, Int> {
            val rows = maxOf(1, (m.n * 4 + texWidth - 1) / texWidth)
            val data = FloatArray(texWidth * rows * 4)
            for (i in 0 until m.n) {
                val o = i * 16
                data[o] = m.pos[3 * i]; data[o + 1] = m.pos[3 * i + 1]; data[o + 2] = m.pos[3 * i + 2]; data[o + 3] = m.rgba[4 * i + 3]
                data[o + 4] = m.cov[6 * i]; data[o + 5] = m.cov[6 * i + 1]; data[o + 6] = m.cov[6 * i + 2]; data[o + 7] = m.cov[6 * i + 3]
                data[o + 8] = m.cov[6 * i + 4]; data[o + 9] = m.cov[6 * i + 5]; data[o + 10] = m.rgba[4 * i]; data[o + 11] = m.rgba[4 * i + 1]
                data[o + 12] = m.rgba[4 * i + 2]
            }
            return data to rows
        }
    }

    private val lock = Any()
    private var pendingModel: SplatModel? = null
    private var currentModel: SplatModel? = null
    private var pendingOrder: IntArray? = null
    private var keepOrder = false
    private var view = FloatArray(16)
    private var proj = FloatArray(16)
    private var focal = 1f
    private var viewportW = 1
    private var viewportH = 1

    // GL objects (GL thread only)
    private var program = 0
    private var texture = 0
    private var quadVbo = 0
    private var indexVbo = 0
    private var vao = 0
    private var count = 0
    private var uView = -1; private var uProj = -1; private var uFocal = -1; private var uViewport = -1
    private var uTexWidth = -1; private var uData = -1
    private var failed = false

    fun setModel(m: SplatModel) = synchronized(lock) { pendingModel = m; pendingOrder = null; keepOrder = false }

    /** Same splats with new colours (e.g. segment highlighting): keeps the current depth order. */
    fun setColors(m: SplatModel) = synchronized(lock) {
        if (pendingModel == null) keepOrder = true
        pendingModel = m
    }

    fun setOrder(order: IntArray) = synchronized(lock) { pendingOrder = order }

    fun setCamera(viewGl: FloatArray, projGl: FloatArray, focalPx: Float, w: Int, h: Int) = synchronized(lock) {
        view = viewGl; proj = projGl; focal = focalPx; viewportW = w; viewportH = h
    }

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        // (Re)created context: every GL object is new; re-upload the model if one was set.
        program = 0; texture = 0; quadVbo = 0; indexVbo = 0; vao = 0; count = 0; failed = false
        synchronized(lock) { if (pendingModel == null) pendingModel = currentModel }
        try {
            program = buildProgram()
            uView = GLES30.glGetUniformLocation(program, "uView")
            uProj = GLES30.glGetUniformLocation(program, "uProj")
            uFocal = GLES30.glGetUniformLocation(program, "uFocal")
            uViewport = GLES30.glGetUniformLocation(program, "uViewport")
            uTexWidth = GLES30.glGetUniformLocation(program, "uTexWidth")
            uData = GLES30.glGetUniformLocation(program, "uData")
            val ids = IntArray(2)
            GLES30.glGenBuffers(2, ids, 0)
            quadVbo = ids[0]; indexVbo = ids[1]
            val quad = floatArrayOf(-2f, -2f, 2f, -2f, 2f, 2f, -2f, 2f)
            GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, quadVbo)
            GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, quad.size * 4, floatBuffer(quad), GLES30.GL_STATIC_DRAW)
            val va = IntArray(1)
            GLES30.glGenVertexArrays(1, va, 0)
            vao = va[0]
            GLES30.glBindVertexArray(vao)
            GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, quadVbo)
            GLES30.glEnableVertexAttribArray(0)
            GLES30.glVertexAttribPointer(0, 2, GLES30.GL_FLOAT, false, 8, 0)
            GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, indexVbo)
            GLES30.glEnableVertexAttribArray(1)
            GLES30.glVertexAttribIPointer(1, 1, GLES30.GL_UNSIGNED_INT, 4, 0)
            GLES30.glVertexAttribDivisor(1, 1)
            GLES30.glBindVertexArray(0)
            val tex = IntArray(1)
            GLES30.glGenTextures(1, tex, 0)
            texture = tex[0]
            checkGl("setup")
        } catch (e: Exception) {
            fail("OpenGL setup failed: ${e.message}")
        }
        GLES30.glClearColor(0.157f, 0.157f, 0.157f, 1f)
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        GLES30.glViewport(0, 0, width, height)
    }

    override fun onDrawFrame(gl: GL10?) {
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT)
        if (failed || program == 0) return
        val model: SplatModel?
        val order: IntArray?
        val keep: Boolean
        val v: FloatArray; val p: FloatArray; val f: Float; val w: Int; val h: Int
        synchronized(lock) {
            model = pendingModel; pendingModel = null
            order = pendingOrder; pendingOrder = null
            keep = keepOrder; keepOrder = false
            v = view; p = proj; f = focal; w = viewportW; h = viewportH
        }
        try {
            if (model != null) upload(model, keep)
            if (order != null && order.size == count) {
                GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, indexVbo)
                GLES30.glBufferSubData(GLES30.GL_ARRAY_BUFFER, 0, count * 4, intBuffer(order))
            }
            if (count == 0) return
            GLES30.glDisable(GLES30.GL_DEPTH_TEST)
            GLES30.glDepthMask(false)
            GLES30.glEnable(GLES30.GL_BLEND)
            GLES30.glBlendFunc(GLES30.GL_ONE, GLES30.GL_ONE_MINUS_SRC_ALPHA)
            GLES30.glUseProgram(program)
            GLES30.glUniformMatrix4fv(uView, 1, false, v, 0)
            GLES30.glUniformMatrix4fv(uProj, 1, false, p, 0)
            GLES30.glUniform2f(uFocal, f, f)
            GLES30.glUniform2f(uViewport, w.toFloat(), h.toFloat())
            GLES30.glUniform1i(uTexWidth, TEX_WIDTH)
            GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, texture)
            GLES30.glUniform1i(uData, 0)
            GLES30.glBindVertexArray(vao)
            GLES30.glDrawArraysInstanced(GLES30.GL_TRIANGLE_FAN, 0, 4, count)
            GLES30.glBindVertexArray(0)
            checkGl("draw")
        } catch (e: Exception) {
            fail("Drawing failed: ${e.message}")
        }
    }

    private fun upload(m: SplatModel, keepOrder: Boolean = false) {
        val maxSize = IntArray(1)
        GLES30.glGetIntegerv(GLES30.GL_MAX_TEXTURE_SIZE, maxSize, 0)
        val (data, rows) = pack(m)
        if (rows > maxSize[0]) throw IllegalStateException("model too large for the GPU texture (${m.n} splats)")
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, texture)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_NEAREST)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_NEAREST)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexImage2D(
            GLES30.GL_TEXTURE_2D, 0, GLES30.GL_RGBA32F, TEX_WIDTH, rows, 0, GLES30.GL_RGBA, GLES30.GL_FLOAT, floatBuffer(data),
        )
        if (!(keepOrder && count == m.n)) {
            // initial order: file order until the first sort arrives
            val identity = IntArray(m.n) { it }
            GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, indexVbo)
            GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, m.n * 4, intBuffer(identity), GLES30.GL_DYNAMIC_DRAW)
        }
        count = m.n
        currentModel = m
        checkGl("upload")
        Log.i(TAG, "Uploaded ${m.n} splats ($rows texture rows)")
    }

    private fun buildProgram(): Int {
        val vs = compile(GLES30.GL_VERTEX_SHADER, VERTEX_SHADER)
        val fs = compile(GLES30.GL_FRAGMENT_SHADER, FRAGMENT_SHADER)
        val prog = GLES30.glCreateProgram()
        GLES30.glAttachShader(prog, vs)
        GLES30.glAttachShader(prog, fs)
        GLES30.glLinkProgram(prog)
        val ok = IntArray(1)
        GLES30.glGetProgramiv(prog, GLES30.GL_LINK_STATUS, ok, 0)
        if (ok[0] == 0) throw IllegalStateException("link: " + GLES30.glGetProgramInfoLog(prog))
        return prog
    }

    private fun compile(type: Int, src: String): Int {
        val s = GLES30.glCreateShader(type)
        GLES30.glShaderSource(s, src)
        GLES30.glCompileShader(s)
        val ok = IntArray(1)
        GLES30.glGetShaderiv(s, GLES30.GL_COMPILE_STATUS, ok, 0)
        if (ok[0] == 0) {
            val kind = if (type == GLES30.GL_VERTEX_SHADER) "vertex" else "fragment"
            throw IllegalStateException("$kind shader: " + GLES30.glGetShaderInfoLog(s))
        }
        return s
    }

    private fun checkGl(where: String) {
        val e = GLES30.glGetError()
        if (e != GLES30.GL_NO_ERROR) throw IllegalStateException("GL error 0x${Integer.toHexString(e)} in $where")
    }

    private fun fail(message: String) {
        failed = true
        Log.e(TAG, message)
        onError(message)
    }

    private fun floatBuffer(a: FloatArray) =
        ByteBuffer.allocateDirect(a.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().apply { put(a); (this as java.nio.Buffer).position(0) }

    private fun intBuffer(a: IntArray) =
        ByteBuffer.allocateDirect(a.size * 4).order(ByteOrder.nativeOrder()).asIntBuffer().apply { put(a); (this as java.nio.Buffer).position(0) }
}
