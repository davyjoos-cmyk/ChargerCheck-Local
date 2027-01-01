package be.chargercheck.local.scene

import android.opengl.GLES30.*
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

/**
 * Tekent de ruimte met de vier opstellingen. Alleen OpenGL ES 3.0 en rekenwerk; alle aanroepen op de tekenthread.
 * [face] levert de cijfers van de wijzerplaat als vierkant grijsbeeld van [FACE] x [FACE].
 */
class SceneRenderer(private val face: (top: Float) -> ByteBuffer) {

    private class Program(val id: Int) {
        private val places = HashMap<String, Int>()
        operator fun get(name: String) = places.getOrPut(name) { glGetUniformLocation(id, name) }
    }

    private class Mesh(val vao: Int, val count: Int)
    private class Target(val frame: Int, val texture: Int, val width: Int, val height: Int)

    private lateinit var sky: Program
    private lateinit var floor: Program
    private lateinit var solid: Program
    private lateinit var glass: Program
    private lateinit var liquid: Program
    private lateinit var particles: Program
    private lateinit var bolt: Program
    private lateinit var gauge: Program
    private lateinit var bar: Program
    private lateinit var down: Program
    private lateinit var up: Program
    private lateinit var final: Program

    private val meshes = HashMap<String, Mesh>()
    private var emptyVao = 0
    private var faceTexture = 0
    private var faceTop = -1f

    private var width = 0
    private var height = 0
    private var multi = 0
    private var multiColor = 0
    private var multiDepth = 0
    private var resolved: Target? = null
    private var glow: List<Target> = emptyList()

    // Toestand die tussen de beelden meeloopt.
    private var time = 0.0
    private var level = -1.0
    private var needle = 0.0
    private var flow = 0.0
    private var power = 0.0
    private var heat = doubleArrayOf(0.1, 0.5, 0.9)
    private val slosh = DoubleArray(4)
    private var lastYaw = 0f
    private var spread = 0.0
    private var cockpit = 0.0

    // ---- Voorbereiding ----

    fun init() {
        meshes.clear()
        faceTop = -1f
        multi = 0
        resolved = null
        glow = emptyList()
        sky = program(Shaders.FULL_VS, Shaders.SKY_FS)
        floor = program(Shaders.FULL_VS, Shaders.FLOOR_FS)
        solid = program(Shaders.SOLID_VS, Shaders.SOLID_FS)
        glass = program(Shaders.SOLID_VS, Shaders.GLASS_FS)
        liquid = program(Shaders.LIQUID_VS, Shaders.LIQUID_FS)
        particles = program(Shaders.PARTICLE_VS, Shaders.PARTICLE_FS)
        bolt = program(Shaders.BOLT_VS, Shaders.BOLT_FS)
        gauge = program(Shaders.SOLID_VS, Shaders.GAUGE_FS)
        bar = program(Shaders.BAR_VS, Shaders.BAR_FS)
        down = program(Shaders.FULL_VS, Shaders.DOWN_FS)
        up = program(Shaders.FULL_VS, Shaders.UP_FS)
        final = program(Shaders.FULL_VS, Shaders.FINAL_FS)
        emptyVao = one { glGenVertexArrays(1, it, 0) }
        buildMeshes()
        faceTexture = one { glGenTextures(1, it, 0) }
        glBindTexture(GL_TEXTURE_2D, faceTexture)
        smooth()
    }

    private fun buildMeshes() {
        fun put(name: String, data: MeshData) { meshes[name] = upload(data) }
        put("base", Meshes.lathe(0.0 to 0.0, .78 to 0.0, .84 to .05, .84 to .15, .80 to .19, .74 to .20, .74 to .25, .70 to .27, .0 to .27))
        put("cap", Meshes.lathe(0.0 to 0.0, .70 to 0.0, .74 to .02, .74 to .07, .80 to .08, .84 to .12, .84 to .20, .78 to .26, .40 to .27,
            .36 to .29, .34 to .42, .30 to .46, 0.0 to .46))
        put("ring", Meshes.lathe(.755 to 0.0, .775 to .008, .775 to .030, .755 to .038, segments = 96))
        put("glass", Meshes.lathe(.70 to 0.0, .70 to 2.16, segments = 96))
        put("liquid", Meshes.lathe(1.0 to 0.0, 1.0 to 1.0, segments = 72))
        put("surface", Meshes.disc())
        put("pipe", Meshes.lathe(.085 to 0.0, .085 to 2.16, segments = 24))
        // Wattmeter.
        put("bezel", Meshes.lathe(1.30 to -.16, 1.52 to -.12, 1.56 to -.02, 1.52 to .08, 1.44 to .13, 1.38 to .11, 1.35 to .02, segments = 128))
        put("plate", Meshes.disc(4, 96))
        put("scale", Meshes.arc(1.13, 1.27, GAUGE_START, GAUGE_SWEEP))
        put("needle", Meshes.box(.56, .012, .020, .008))
        put("hub", Meshes.lathe(0.0 to .11, .09 to .11, .13 to .08, .15 to .0))
        // Testbank.
        put("bench", Meshes.box(2.15, .09, .95, .05))
        put("leg", Meshes.box(.10, .22, .70, .04))
        put("charger", Meshes.box(.48, .52, .34, .09))
        put("strip", Meshes.box(.30, .022, .012, .008))
        put("prong", Meshes.box(.14, .035, .10, .02))
        put("plug", Meshes.box(.055, .09, .035, .02))
        put("phone", Meshes.box(.50, .98, .045, .04))
        put("screen", Meshes.box(.46, .94, .008, .006))
        put("cable", Meshes.tube(.030, doubleArrayOf(-.80, -.62, .05), doubleArrayOf(.0, -.70, .75),
            doubleArrayOf(.50, -1.14, .95), doubleArrayOf(1.12, -1.0, .27)))
        // Opengewerkte batterij.
        put("can", Meshes.lathe(0.0 to 0.0, .56 to 0.0, .62 to .05, .62 to .30, .56 to .34, .0 to .34))
        put("roll", Meshes.lathe(0.0 to 0.0, .97 to 0.0, 1.0 to .03, 1.0 to .97, .97 to 1.0, 0.0 to 1.0))
        put("shell", Meshes.lathe(.60 to 0.0, .60 to 1.0, segments = 96))
        put("rod", Meshes.lathe(0.0 to 0.0, .05 to 0.0, .05 to 1.0, 0.0 to 1.0, segments = 20))
        put("bar", Meshes.box(1.0, 1.0, 1.0, 0.0, unit = true))
        put("rail", Meshes.box(3.6, .035, .30, .02))
    }

    private fun program(vertex: String, fragment: String): Program {
        fun compile(type: Int, source: String): Int {
            val shader = glCreateShader(type)
            glShaderSource(shader, source)
            glCompileShader(shader)
            val ok = one { glGetShaderiv(shader, GL_COMPILE_STATUS, it, 0) }
            check(ok != 0) { "Shader: ${glGetShaderInfoLog(shader)}" }
            return shader
        }
        val id = glCreateProgram()
        for (s in listOf(compile(GL_VERTEX_SHADER, vertex), compile(GL_FRAGMENT_SHADER, fragment))) {
            glAttachShader(id, s)
            glDeleteShader(s)
        }
        glLinkProgram(id)
        check(one { glGetProgramiv(id, GL_LINK_STATUS, it, 0) } != 0) { "Programma: ${glGetProgramInfoLog(id)}" }
        return Program(id)
    }

    private inline fun one(call: (IntArray) -> Unit): Int = IntArray(1).also(call)[0]

    private fun upload(data: MeshData): Mesh {
        val vao = one { glGenVertexArrays(1, it, 0) }
        glBindVertexArray(vao)
        glBindBuffer(GL_ARRAY_BUFFER, one { glGenBuffers(1, it, 0) })
        val v = ByteBuffer.allocateDirect(data.vertices.size * 4).order(ByteOrder.nativeOrder())
        v.asFloatBuffer().put(data.vertices)
        glBufferData(GL_ARRAY_BUFFER, v.capacity(), v, GL_STATIC_DRAW)
        glBindBuffer(GL_ELEMENT_ARRAY_BUFFER, one { glGenBuffers(1, it, 0) })
        val i = ByteBuffer.allocateDirect(data.indices.size * 2).order(ByteOrder.nativeOrder())
        i.asShortBuffer().put(data.indices)
        glBufferData(GL_ELEMENT_ARRAY_BUFFER, i.capacity(), i, GL_STATIC_DRAW)
        for ((place, size, offset) in listOf(Triple(0, 3, 0), Triple(1, 3, 12), Triple(2, 2, 24))) {
            glEnableVertexAttribArray(place)
            glVertexAttribPointer(place, size, GL_FLOAT, false, 32, offset)
        }
        glBindVertexArray(0)
        return Mesh(vao, data.indices.size)
    }

    private fun smooth() {
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR)
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR)
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE)
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE)
    }

    // ---- Beeldbuffers ----

    fun resize(w: Int, h: Int) {
        if (w == width && h == height && resolved != null) return
        free()
        width = w
        height = h
        // Zwevende komma houdt felle gloed vast; niet elk toestel kan daarin tekenen.
        for (format in intArrayOf(GL_R11F_G11F_B10F, GL_RGBA8)) {
            resolved = target(w, h, format)
            val first = resolved ?: continue
            val sizes = (1..5).map { max(2, w shr it) to max(2, h shr it) }
            glow = sizes.mapNotNull { (x, y) -> target(x, y, format) }
            if (makeMulti(w, h, format) && glow.size == sizes.size && first.frame != 0) return
            free()
        }
        error("Dit toestel kan geen beeldbuffer maken")
    }

    private fun free() {
        for (t in glow + listOfNotNull(resolved)) {
            glDeleteFramebuffers(1, intArrayOf(t.frame), 0)
            glDeleteTextures(1, intArrayOf(t.texture), 0)
        }
        glow = emptyList()
        resolved = null
        if (multi != 0) {
            glDeleteFramebuffers(1, intArrayOf(multi), 0)
            glDeleteRenderbuffers(2, intArrayOf(multiColor, multiDepth), 0)
            multi = 0
        }
    }

    private fun target(w: Int, h: Int, format: Int): Target? {
        val texture = one { glGenTextures(1, it, 0) }
        glBindTexture(GL_TEXTURE_2D, texture)
        glTexStorage2D(GL_TEXTURE_2D, 1, format, w, h)
        smooth()
        val frame = one { glGenFramebuffers(1, it, 0) }
        glBindFramebuffer(GL_FRAMEBUFFER, frame)
        glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, texture, 0)
        if (glCheckFramebufferStatus(GL_FRAMEBUFFER) == GL_FRAMEBUFFER_COMPLETE) return Target(frame, texture, w, h)
        glDeleteFramebuffers(1, intArrayOf(frame), 0)
        glDeleteTextures(1, intArrayOf(texture), 0)
        return null
    }

    /** Vier monsters per pixel: gladde randen. */
    private fun makeMulti(w: Int, h: Int, format: Int): Boolean {
        multi = one { glGenFramebuffers(1, it, 0) }
        multiColor = one { glGenRenderbuffers(1, it, 0) }
        multiDepth = one { glGenRenderbuffers(1, it, 0) }
        glBindFramebuffer(GL_FRAMEBUFFER, multi)
        glBindRenderbuffer(GL_RENDERBUFFER, multiColor)
        glRenderbufferStorageMultisample(GL_RENDERBUFFER, 4, format, w, h)
        glFramebufferRenderbuffer(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_RENDERBUFFER, multiColor)
        glBindRenderbuffer(GL_RENDERBUFFER, multiDepth)
        glRenderbufferStorageMultisample(GL_RENDERBUFFER, 4, GL_DEPTH_COMPONENT24, w, h)
        glFramebufferRenderbuffer(GL_FRAMEBUFFER, GL_DEPTH_ATTACHMENT, GL_RENDERBUFFER, multiDepth)
        return glCheckFramebufferStatus(GL_FRAMEBUFFER) == GL_FRAMEBUFFER_COMPLETE
    }

    // ---- Eén beeld ----

    private lateinit var vp: Matrix
    private var eye = DoubleArray(3)
    private var glowAt = DoubleArray(3)
    private var dim = 1f
    private var flash = 0.0

    /** [screenHeight] is de hoogte van de pagina in dezelfde eenheid als het podium. */
    fun draw(s: SceneState, screenWidth: Int, screenHeight: Int, dt: Double, output: Int = 0) {
        animate(s, min(dt, 0.1))
        val station = s.station.toDouble()
        val a = CAMERAS[station.toInt().coerceIn(0, 3)]
        val b = CAMERAS[(station.toInt() + 1).coerceIn(0, 3)]
        val part = station - station.toInt()
        fun mix(i: Int) = a[i] + (b[i] - a[i]) * part
        val pitch = mix(0) + s.tiltY * 0.05
        val camX = station * SPACING + s.tiltX * 0.35
        // Tussen twee opstellingen neemt de camera wat afstand.
        val away = CAMERA * (1 + 0.25 * sin(part * PI))
        eye = doubleArrayOf(camX, mix(2) + sin(pitch) * away, cos(pitch) * away)

        val stage = s.stage
        val focus = 2 * CAMERA / max(mix(1), mix(3) * stage.height / max(stage.width, 1f))
        val fy = focus * stage.height / screenHeight
        val fx = fy * screenHeight / screenWidth
        val ox = (stage.x + stage.width / 2) / screenWidth * 2.0 - 1
        val oy = 1 - (stage.y + stage.height / 2) / screenHeight * 2.0
        vp = Matrix.projection(fx, fy, ox, oy, 0.5, 60.0) * Matrix.view(eye[0], eye[1], eye[2], pitch)

        glBindFramebuffer(GL_FRAMEBUFFER, multi)
        glViewport(0, 0, width, height)
        glClear(GL_DEPTH_BUFFER_BIT or GL_COLOR_BUFFER_BIT)
        glDisable(GL_CULL_FACE)
        glDisable(GL_BLEND)
        glDisable(GL_DEPTH_TEST)

        fun backdrop(p: Program) {
            glUseProgram(p.id)
            glUniform4f(p["uProj"], fx.toFloat(), fy.toFloat(), ox.toFloat(), oy.toFloat())
            glUniform2f(p["uPitch"], cos(pitch).toFloat(), sin(pitch).toFloat())
            vec(p["uEye"], eye)
            glUniform1f(p["uTime"], time.toFloat())
            glUniform2f(p["uTilt"], s.tiltX, s.tiltY)
            vec(p["uGlow"], heat)
            glUniform1f(p["uPower"], (0.35 + power * 0.65).toFloat())
            glUniform1f(p["uFlash"], flash.toFloat())
            glUniform1f(p["uFloor"], FLOOR.toFloat())
            glBindVertexArray(emptyVao)
            glDrawArrays(GL_TRIANGLES, 0, 3)
        }
        backdrop(sky)

        val screenVp = vp
        if (!s.backdrop) {
            glEnable(GL_DEPTH_TEST)
            dim = 0.55f
            vp = screenVp * Matrix.mirror(FLOOR)
            models(s, mirrored = true)
            glDisable(GL_DEPTH_TEST)
            vp = screenVp
        }
        dim = 1f
        glEnable(GL_BLEND)
        glBlendFuncSeparate(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA, GL_ZERO, GL_ONE)
        backdrop(floor)
        glDisable(GL_BLEND)
        if (!s.backdrop) {
            glEnable(GL_DEPTH_TEST)
            glClear(GL_DEPTH_BUFFER_BIT)
            models(s, mirrored = false)
        }
        dust(camX)

        glBindFramebuffer(GL_READ_FRAMEBUFFER, multi)
        glBindFramebuffer(GL_DRAW_FRAMEBUFFER, resolved!!.frame)
        glBlitFramebuffer(0, 0, width, height, 0, 0, width, height, GL_COLOR_BUFFER_BIT, GL_NEAREST)
        glBindFramebuffer(GL_FRAMEBUFFER, multi)
        glInvalidateFramebuffer(GL_FRAMEBUFFER, 2, intArrayOf(GL_COLOR_ATTACHMENT0, GL_DEPTH_ATTACHMENT), 0)
        finish(output)
    }

    private fun animate(s: SceneState, dt: Double) {
        time += dt
        if (time > 3600) time -= 3600
        fun ease(now: Double, goal: Double, speed: Double) = now + (goal - now) * (1 - exp(-dt * speed))
        level = if (level < 0) s.level.toDouble() else ease(level, s.level.toDouble(), 2.5)
        val strength = (abs(s.watts) / 60.0).coerceIn(0.0, 1.0).pow(0.6)
        power = ease(power, if (s.plugged) 0.25 + 0.75 * strength else 0.15 + 0.35 * strength, 3.0)
        // Sneller bij meer watt, omgekeerd bij ontladen.
        flow += dt * (if (s.watts >= 0) 1 else -1) * (0.05 + 0.55 * strength)
        val wanted = heatColor(s.temperature.toDouble())
        heat = DoubleArray(3) { ease(heat[it], wanted[it], 2.0) }
        flash = if (s.sincePlug < 1.6f) (1 - s.sincePlug / 1.6).pow(1.5) else 0.0
        needle = ease(needle, (abs(s.watts) / s.scaleTop).toDouble().coerceIn(0.0, 1.03), 5.0)
        cockpit = ease(cockpit, if (s.cockpit) 1.0 else 0.0, 5.0)
        spread = ease(spread, if (abs(s.station - 2) < 0.4) 1.0 else 0.0, 2.2)

        // Klotsen: een gedempte veer die naar de kanteling trekt en een duw krijgt bij het draaien.
        val push = ((s.yaw - lastYaw) * 0.55).coerceIn(-0.25, 0.25)
        lastYaw = s.yaw
        slosh[1] += push * 3
        val goals = doubleArrayOf(s.tiltX * 0.55, s.tiltY * 0.35)
        for (k in 0..1) {
            slosh[k * 2 + 1] += ((goals[k] - slosh[k * 2]) * 38 - slosh[k * 2 + 1] * 2.4) * dt
            slosh[k * 2] = (slosh[k * 2] + slosh[k * 2 + 1] * dt).coerceIn(-0.45, 0.45)
        }
    }

    private fun models(s: SceneState, mirrored: Boolean) {
        fun near(i: Int) = abs(s.station - i) < 0.62
        if (near(0)) live(s, mirrored)
        if (near(1)) bench(s)
        if (near(2)) opened(s, mirrored)
        if (near(3)) history(s)
    }

    // ---- Hulp bij het tekenen ----

    private fun vec(place: Int, v: DoubleArray) = glUniform3f(place, v[0].toFloat(), v[1].toFloat(), v[2].toFloat())

    private fun common(p: Program, model: Matrix) {
        glUseProgram(p.id)
        glUniformMatrix4fv(p["uVP"], 1, false, vp.m, 0)
        glUniformMatrix4fv(p["uModel"], 1, false, model.m, 0)
        vec(p["uEye"], eye)
        vec(p["uGlow"], DoubleArray(3) { heat[it] * (0.3 + 0.7 * power + flash * 2) })
        glUniform1f(p["uDim"], dim)
        glUniform1f(p["uTime"], time.toFloat())
    }

    private fun mesh(name: String) {
        val m = meshes.getValue(name)
        glBindVertexArray(m.vao)
        glDrawElements(GL_TRIANGLES, m.count, GL_UNSIGNED_SHORT, 0)
    }

    private fun part(
        name: String, model: Matrix, albedo: DoubleArray, metal: Double, rough: Double, kind: Int = 0,
        emission: DoubleArray = BLACK, p: DoubleArray = ZERO
    ) {
        common(solid, model)
        vec(solid["uAlbedo"], albedo)
        vec(solid["uEmis"], emission)
        vec(solid["uGlowPos"], glowAt)
        glUniform2f(solid["uMR"], metal.toFloat(), rough.toFloat())
        glUniform1i(solid["uKind"], kind)
        glUniform4f(solid["uP"], p[0].toFloat(), p[1].toFloat(), p[2].toFloat(), 0f)
        mesh(name)
    }

    private fun times(c: DoubleArray, f: Double) = DoubleArray(3) { c[it] * f }

    /** Glas: eerst de achterkant, dan de voorkant. */
    private fun glassPart(name: String, model: Matrix, back: Boolean) {
        common(glass, model)
        glUniform1f(glass["uBack"], if (back) 1f else 0f)
        glEnable(GL_BLEND)
        glBlendFuncSeparate(GL_ONE, GL_ONE_MINUS_SRC_ALPHA, GL_ZERO, GL_ONE)
        glDepthMask(false)
        glEnable(GL_CULL_FACE)
        glCullFace(if (back) GL_BACK else GL_FRONT)
        mesh(name)
        glDisable(GL_CULL_FACE)
        glDepthMask(true)
        glDisable(GL_BLEND)
    }

    private fun light(mode: Int, count: Int, origin: DoubleArray, color: DoubleArray, amount: Double, base: Double, top: Double) {
        glUseProgram(particles.id)
        glUniformMatrix4fv(particles["uVP"], 1, false, vp.m, 0)
        glUniform1f(particles["uPhase"], (flow - Math.floor(flow / 1000) * 1000).toFloat())
        glUniform1f(particles["uTime"], time.toFloat())
        // Grootte in pixels volgt de hoogte van één eenheid op het scherm.
        glUniform1f(particles["uScale"], (pixelScale * height).toFloat())
        glUniform1f(particles["uAmount"], amount.toFloat())
        glUniform1f(particles["uTop"], top.toFloat())
        glUniform1f(particles["uBase"], base.toFloat())
        glUniform1i(particles["uMode"], mode)
        vec(particles["uOrigin"], origin)
        vec(particles["uColor"], color)
        additive { glDrawArrays(GL_POINTS, 0, count) }
    }

    private val pixelScale get() = vp.m.let { Math.hypot(it[5].toDouble(), it[9].toDouble()) }

    private inline fun additive(draw: () -> Unit) {
        glBindVertexArray(emptyVao)
        glEnable(GL_BLEND)
        glBlendFuncSeparate(GL_ONE, GL_ONE, GL_ZERO, GL_ONE)
        glDepthMask(false)
        draw()
        glDepthMask(true)
        glDisable(GL_BLEND)
    }

    private fun dust(x: Double) {
        glEnable(GL_DEPTH_TEST)
        light(2, 70, doubleArrayOf(x, 0.0, 0.0), doubleArrayOf(.45, .75, .80), 1.0, 0.0, 0.0)
        glDisable(GL_DEPTH_TEST)
    }

    // ---- Live: batterij of wattmeter ----

    private fun live(s: SceneState, mirrored: Boolean) {
        // De twee modellen draaien om elkaar heen bij het wisselen.
        if (cockpit < 0.98) battery(s, mirrored, cockpit)
        if (cockpit > 0.02) cockpit(s, 1 - cockpit)
    }

    private fun battery(s: SceneState, mirrored: Boolean, gone: Double) {
        val bottom = FLOOR
        val place = Matrix.move(gone * -4.5, 0.0, gone * -3) * Matrix.turnY(s.yaw.toDouble() + gone * 2)
        fun at(y: Double) = place * Matrix.move(0.0, y, 0.0)
        val low = bottom + .28
        val high = bottom + .24 + 2.10
        val surface = low + (high - low) * (level / 100).coerceIn(0.02, 1.0)
        glowAt = doubleArrayOf(gone * -4.5, (low + surface) / 2, .9)

        part("base", at(bottom), STEEL, 1.0, .26, 1)
        part("ring", at(bottom + .255), DARK, .0, .4, 0, times(heat, 1.6 + power * 2.5 + flash * 6))
        part("cap", at(bottom + 2.36), STEEL, 1.0, .24, 1)
        part("ring", at(bottom + 2.37), DARK, .0, .4, 0, times(heat, .35 + power * 1.2 + flash * 6))
        part("pipe", at(bottom + .24), DARK, 1.0, .3)
        if (!mirrored) glassPart("glass", at(bottom + .24), back = true)

        common(liquid, place)
        glUniform4f(liquid["uLiquid"], low.toFloat(), surface.toFloat(), .655f, high.toFloat())
        // De helling staat in de ruimte vast, ook als de batterij zelf draait.
        val turn = s.yaw.toDouble()
        glUniform2f(liquid["uSlosh"], (slosh[0] * cos(turn) - slosh[2] * sin(turn)).toFloat(), (slosh[0] * sin(turn) + slosh[2] * cos(turn)).toFloat())
        glUniform1f(liquid["uRough"], (.012 + .020 * power + .05 * flash + min(abs(slosh[1]) * .02, .03)).toFloat())
        glUniform1f(liquid["uPower"], (power + flash * 2).toFloat())
        glUniform1f(liquid["uFlow"], (if (s.watts >= 0) 1 else -1) * (.4 + 2 * power).toFloat())
        glUniform1f(liquid["uCap"], 0f)
        mesh("liquid")
        glUniform1f(liquid["uCap"], 1f)
        mesh("surface")

        if (mirrored) return
        val origin = doubleArrayOf(gone * -4.5, 0.0, gone * -3)
        glDisable(GL_DEPTH_TEST)
        light(1, 46, origin, times(heat, .9), if (level > 4) .9 else 0.0, low, surface)
        glEnable(GL_DEPTH_TEST)
        glassPart("glass", at(bottom + .24), back = false)
        if (gone < .3) {
            val busy = if (abs(s.watts) < .3) 0.0 else .18 + .82 * power
            light(0, 320, origin, if (s.watts >= 0) times(heat, 1.2) else times(heat, .7), busy, low, surface)
            if (flash > .02) bolts()
        }
    }

    private fun bolts() {
        glUseProgram(bolt.id)
        glUniformMatrix4fv(bolt["uVP"], 1, false, vp.m, 0)
        vec(bolt["uOrigin"], ZERO)
        vec(bolt["uColor"], heat)
        glUniform1f(bolt["uFlash"], flash.toFloat())
        glUniform1f(bolt["uBase"], FLOOR.toFloat())
        glUniform1f(bolt["uTop"], (FLOOR + 2.4).toFloat())
        glUniform1f(bolt["uWidth"], .035f)
        additive {
            for (i in 1..4) {
                // Om de 70 ms een andere vorm.
                glUniform1f(bolt["uSeed"], (i * 1.7 + Math.floor(time * 14) * .61 % 50).toFloat())
                glDrawArrays(GL_TRIANGLE_STRIP, 0, 50)
            }
        }
    }

    private fun cockpit(s: SceneState, gone: Double) {
        if (s.scaleTop != faceTop) {
            faceTop = s.scaleTop
            glBindTexture(GL_TEXTURE_2D, faceTexture)
            glPixelStorei(GL_UNPACK_ALIGNMENT, 1)
            glTexImage2D(GL_TEXTURE_2D, 0, GL_R8, FACE, FACE, 0, GL_RED, GL_UNSIGNED_BYTE, face(s.scaleTop))
        }
        val lean = .30 + s.tiltY * .1
        val turn = (s.yaw.toDouble()).let { sin(it) * .5 }
        val place = Matrix.move(gone * 4.5, .06, gone * -3) * Matrix.turnY(turn - gone * 2) * Matrix.turnX(PI / 2 - lean)
        glowAt = doubleArrayOf(gone * 4.5, .1, 1.0)
        part("bezel", place, STEEL, 1.0, .20, 1)
        glActiveTexture(GL_TEXTURE0)
        glBindTexture(GL_TEXTURE_2D, faceTexture)
        part("plate", place * scale(1.36), DARK, .0, .4, 6, p = doubleArrayOf(1.0, 0.0, 0.0))
        common(gauge, place * Matrix.move(0.0, .03, 0.0))
        glUniform4f(gauge["uP"], needle.toFloat(), (s.peak / s.scaleTop).coerceIn(0f, 1f), 0f, 0f)
        mesh("scale")
        val angle = GAUGE_START + GAUGE_SWEEP * needle
        val hand = place * Matrix.turnY(-angle) * Matrix.move(.50, .075, 0.0)
        part("needle", hand, DARK, .0, .3, 0, doubleArrayOf(3.6, .55, .18))
        part("hub", place * Matrix.move(0.0, .02, 0.0), STEEL, 1.0, .18, 1)
    }

    private fun scale(f: Double) = Matrix(FloatArray(16) { if (it == 15) 1f else if (it % 5 == 0) f.toFloat() else 0f })
    private fun stretch(x: Double, y: Double, z: Double) =
        Matrix(FloatArray(16) { when (it) { 0 -> x.toFloat(); 5 -> y.toFloat(); 10 -> z.toFloat(); 15 -> 1f; else -> 0f } })

    // ---- Testen: de testbank ----

    private fun bench(s: SceneState) {
        val place = Matrix.move(SPACING, 0.0, 0.0) * Matrix.turnY(-.10 + s.yaw.toDouble().let { sin(it) * .6 })
        fun at(x: Double, y: Double, z: Double) = place * Matrix.move(x, y, z)
        val on = if (s.plugged) .35 + power + flash * 2 else 0.0
        glowAt = doubleArrayOf(SPACING + .9, -.2, 1.0)
        part("bench", at(0.0, -1.12, 0.0), STEEL, 1.0, .34, 1)
        part("leg", at(-1.75, FLOOR + .20, 0.0), DARK, 1.0, .4)
        part("leg", at(1.75, FLOOR + .20, 0.0), DARK, 1.0, .4)
        part("charger", at(-1.28, -.50, 0.0), doubleArrayOf(.62, .66, .68), .0, .32)
        part("strip", at(-1.28, -.24, .345), DARK, .0, .3, 4, if (on > 0) times(heat, 1.2 + on * 3) else doubleArrayOf(.05, .06, .06))
        part("prong", at(-1.88, -.42, 0.0), STEEL, 1.0, .2)
        part("prong", at(-1.88, -.62, 0.0), STEEL, 1.0, .2)
        val cable = if (on > 0) times(heat, .7 + on) else doubleArrayOf(.015, .02, .02)
        part("cable", at(0.0, 0.0, 0.0), doubleArrayOf(.10, .11, .12), .0, .4, 3, cable, doubleArrayOf(0.0, flow * 2.2, 0.0))
        val phone = at(1.12, .05, .12) * Matrix.turnX(-.14)
        part("plug", phone * Matrix.move(0.0, -1.03, 0.0), STEEL, 1.0, .3)
        part("phone", phone, doubleArrayOf(.10, .12, .14), 1.0, .22)
        part("screen", phone * Matrix.move(0.0, 0.0, .042), DARK, .0, .1, 5,
            times(heat, if (on > 0) .9 else .30), doubleArrayOf(level / 100, flow * 2, 0.0))
    }

    // ---- Batterij: opengewerkt ----

    private fun opened(s: SceneState, mirrored: Boolean) {
        // Liggend, met de lagen uit elkaar geschoven langs de as.
        val place = Matrix.move(2 * SPACING, -.28, 0.0) * Matrix.turnY(-.34 + s.yaw.toDouble().let { sin(it) * .8 }) * Matrix.turnZ(-PI / 2)
        fun at(from: Double, to: Double) = place * Matrix.move(0.0, from + (to - from) * spread, 0.0)
        fun roll(r: Double, length: Double) = stretch(r, length, r)
        val worn = doubleArrayOf(s.capacity.toDouble(), time, ((s.temperature - 38) / 8.0).coerceIn(0.0, 1.0))
        glowAt = doubleArrayOf(2 * SPACING, -.1, 1.1)
        part("rod", at(-1.0, -2.0) * stretch(1.0, 2.0 + 2.0 * spread, 1.0), STEEL, 1.0, .2, 1)
        part("can", at(-1.15, -2.32), STEEL, 1.0, .24, 1)
        part("roll", at(-.85, -1.72) * roll(.52, .95), COPPER, 1.0, .30, 2, times(heat, .95), worn)
        part("roll", at(-.84, -.66) * roll(.46, .62), doubleArrayOf(.50, .54, .55), .0, .6, 1)
        part("roll", at(-.84, .08) * roll(.44, .95), doubleArrayOf(.30, .36, .42), 1.0, .34, 2, times(heat, 1.25), worn)
        part("can", at(.85, 1.72), STEEL, 1.0, .22, 1)
        if (!mirrored) {
            val shell = at(-.85, .78) * stretch(1.0, 1.7 - .55 * spread, 1.0)
            glassPart("shell", shell, back = true)
            glassPart("shell", shell, back = false)
        }
    }

    // ---- Logboek: staven op een tijdlijn ----

    private val barValues = FloatArray(MAX_BARS * 4)

    private fun history(s: SceneState) {
        val place = Matrix.move(3 * SPACING, 0.0, 0.0)
        glowAt = doubleArrayOf(3 * SPACING, -1.0, 1.0)
        part("rail", place * Matrix.move(0.0, FLOOR + .06, 0.0), STEEL, 1.0, .25, 1)
        val total = s.bars.size / 3
        val first = max(0, (s.barScroll - 9).toInt())
        var n = 0
        for (i in first until min(total, first + MAX_BARS)) {
            val x = -(i - s.barScroll) * BAR_STEP
            if (abs(x) > 3.6) continue
            barValues[n * 4] = x
            barValues[n * 4 + 1] = (BAR_BASE + s.bars[i * 3] * BAR_HEIGHT).toFloat()
            barValues[n * 4 + 2] = (BAR_BASE + s.bars[i * 3 + 1] * BAR_HEIGHT).toFloat()
            // Een negatief vermogen markeert de gekozen staaf.
            val w = s.bars[i * 3 + 2].coerceIn(.001f, 1f)
            barValues[n * 4 + 3] = if (i == s.barSelected) -w else w
            n++
        }
        if (n == 0) return
        common(bar, place)
        glUniform4fv(bar["uBar"], n, barValues, 0)
        glUniform4f(bar["uHalf"], .12f, .12f, .035f, 0f)
        val m = meshes.getValue("bar")
        glBindVertexArray(m.vao)
        glDrawElementsInstanced(GL_TRIANGLES, m.count, GL_UNSIGNED_SHORT, 0, n)
    }

    // ---- Nabewerking ----

    private fun pass(p: Program, from: Target, to: Target, cut: Float = 0f) {
        glUseProgram(p.id)
        glBindFramebuffer(GL_FRAMEBUFFER, to.frame)
        glViewport(0, 0, to.width, to.height)
        glActiveTexture(GL_TEXTURE0)
        glBindTexture(GL_TEXTURE_2D, from.texture)
        glUniform1i(p["uTex"], 0)
        glUniform2f(p["uPx"], .5f / from.width, .5f / from.height)
        glUniform1f(p["uCut"], cut)
        glDrawArrays(GL_TRIANGLES, 0, 3)
    }

    private fun finish(output: Int) {
        glDisable(GL_DEPTH_TEST)
        glDisable(GL_BLEND)
        glBindVertexArray(emptyVao)
        val full = resolved!!
        pass(down, full, glow[0], .55f)
        for (i in 1 until glow.size) pass(down, glow[i - 1], glow[i])
        // Terug vergroten en telkens optellen: smalle en brede gloed samen.
        glEnable(GL_BLEND)
        glBlendFuncSeparate(GL_ONE, GL_ONE, GL_ZERO, GL_ONE)
        for (i in glow.size - 1 downTo 1) pass(up, glow[i], glow[i - 1])
        glDisable(GL_BLEND)

        glUseProgram(final.id)
        glBindFramebuffer(GL_FRAMEBUFFER, output)
        glViewport(0, 0, width, height)
        glActiveTexture(GL_TEXTURE1)
        glBindTexture(GL_TEXTURE_2D, glow[0].texture)
        glActiveTexture(GL_TEXTURE0)
        glBindTexture(GL_TEXTURE_2D, full.texture)
        glUniform1i(final["uTex"], 0)
        glUniform1i(final["uBloom"], 1)
        glUniform1f(final["uTime"], time.toFloat())
        glDrawArrays(GL_TRIANGLES, 0, 3)
    }

    companion object {
        const val FACE = 1024
        const val GAUGE_START = 140 * PI / 180
        const val GAUGE_SWEEP = 260 * PI / 180

        /** Afstand tussen twee staven, en de hoogte van het zichtbare deel; nodig om een tik te vertalen. */
        const val BAR_STEP = 0.40f
        const val LOG_WIDTH = 4.2
        const val LOG_HEIGHT = 2.9

        private const val MAX_BARS = 48
        private const val SPACING = 11.0
        private const val CAMERA = 7.0
        private const val FLOOR = -1.5
        private const val BAR_BASE = FLOOR + 0.14
        private const val BAR_HEIGHT = 2.2

        /** Per opstelling: kijkhoek, zichtbare hoogte, hoogte van het middelpunt en minimale breedte. */
        private val CAMERAS = listOf(
            doubleArrayOf(.16, 3.55, -.05, 3.4),
            doubleArrayOf(.24, 2.75, -.45, 4.4),
            doubleArrayOf(.22, 2.4, -.45, 5.1),
            doubleArrayOf(.13, LOG_HEIGHT, -.30, LOG_WIDTH)
        )

        private val STEEL = doubleArrayOf(.56, .60, .62)
        private val COPPER = doubleArrayOf(.85, .46, .26)
        private val DARK = doubleArrayOf(.03, .035, .04)
        private val BLACK = doubleArrayOf(0.0, 0.0, 0.0)
        private val ZERO = BLACK

        private val HEAT = listOf(
            18.0 to doubleArrayOf(.05, .28, 1.0), 27.0 to doubleArrayOf(.04, .62, .85), 32.0 to doubleArrayOf(.05, .92, .48),
            37.0 to doubleArrayOf(.45, .85, .15), 40.0 to doubleArrayOf(1.0, .48, .05), 45.0 to doubleArrayOf(1.0, .10, .03)
        )

        /** Van blauw over groen naar oranje en rood. */
        fun heatColor(celsius: Double): DoubleArray {
            val t = celsius.coerceIn(HEAT.first().first, HEAT.last().first)
            val i = HEAT.indexOfLast { it.first <= t }.coerceAtMost(HEAT.size - 2)
            val (from, a) = HEAT[i]
            val (to, b) = HEAT[i + 1]
            return DoubleArray(3) { a[it] + (b[it] - a[it]) * (t - from) / (to - from) }
        }
    }
}
