package eu.kanade.tachiyomi.ui.player.utils

import android.content.Context
import java.io.File
import java.io.FileOutputStream

/**
 * Anime4K Manager
 * Manages GLSL shaders for real-time anime upscaling
 */
class Anime4KManager(private val context: Context) {

    companion object {
        private const val SHADER_DIR = "shaders"

        // Fuerza con que AniZen Lite levanta las sombras en escenas oscuras (noche).
        // 0.0 = apagado, 1.4 = suave, 1.8 = normal, 2.4 = fuerte. De dia no cambia nada.
        private const val NIGHT_LIFT = "1.80"

        // Color de AniZen Lite: hace aqui lo que antes hacia el panel de video (saturacion 50 = x1.5 y contraste 10 = x1.1),
        // pero sin recortar de golpe los tonos que se pasan: se comprimen suave. Con este modo el panel de video debe
        // quedar en saturacion 0 y contraste 0. Para apagarlo: pon los tres valores en "1.00" y vuelve a 50 y 10 en el panel.
        private const val COLOR_SAT = "1.50"
        private const val COLOR_GAIN = "1.10"
        private const val COLOR_HEADROOM = "1.25"

        // Parametros de AniZen Lite por nivel (Suave ~1/3-1/2 del efecto de Fuerte, Medio ~2/3; el costo en la GPU
        // es el mismo de antes porque WIDE y AA no cambian):
        // WIDE, STEEP, DARK, MAXD, BLACK, THICK, AA, AAAMT, FLAT, SAT, CON, NIGHT, SATK, GAIN, HEAD
        private fun liteParams(q: Quality): Array<String> = when (q) {
            Quality.FAST -> arrayOf("0", "0.80", "1.25", "0.27", "0.17", "0.37", "0", "0.00", "0.50", "0.10", "0.05", NIGHT_LIFT, COLOR_SAT, COLOR_GAIN, COLOR_HEADROOM)
            Quality.BALANCED -> arrayOf("1", "0.95", "1.45", "0.30", "0.25", "0.58", "0", "0.00", "0.70", "0.16", "0.08", NIGHT_LIFT, COLOR_SAT, COLOR_GAIN, COLOR_HEADROOM)
            Quality.HIGH -> arrayOf("1", "1.00", "1.70", "0.32", "0.35", "0.78", "1", "0.85", "0.80", "0.22", "0.12", NIGHT_LIFT, COLOR_SAT, COLOR_GAIN, COLOR_HEADROOM)
        }

        private fun liteFileName(q: Quality) = "AniZen_Lite_${q.suffix}.glsl"

        // Shader de un solo paso (hook OUTPUT). Se escribe en filesDir/shaders al iniciar.
        private const val LITE_TEMPLATE = """
//!DESC AniZen Lite escena
//!HOOK OUTPUT
//!BIND HOOKED
//!SAVE AZSCENE
//!WIDTH 1
//!HEIGHT 1

// Mide que tan oscura es la escena: promedio de brillo de 256 puntos repartidos.
// Es un solo pixel de salida, casi no cuesta nada.
// Color: lo que antes hacia el panel (saturacion y contraste), pero aqui sin recortar de golpe:
// los tonos que se pasaban del limite se comprimen suavemente, asi conservan su gradacion.
#define AZ_SATK @SATK@
#define AZ_GAIN @GAIN@
#define AZ_HEAD @HEAD@

vec3 az_pre(vec3 c) {
    float y = dot(c, vec3(0.2126, 0.7152, 0.0722));
    vec3 v = (vec3(y) + AZ_SATK * (c - vec3(y))) * AZ_GAIN;
    float top = mix(AZ_GAIN, AZ_HEAD, smoothstep(0.15, 0.55, max(v.r, max(v.g, v.b)) - min(v.r, min(v.g, v.b))));
    if (top < 1.0001) return clamp(v, 0.0, 1.0);
    float w = top - 0.8;
    float a = (0.6 - 2.0 * w) / (w * w);
    float b = (-1.0 - 2.0 * a * w) / (3.0 * w * w);
    vec3 x = clamp(v - vec3(0.8), 0.0, w);
    vec3 o = min(v, vec3(0.8)) + x + a * x * x + b * x * x * x;
    return clamp(o, 0.0, 1.0);
}

vec4 hook() {
    float acc = 0.0;
    for (int i = 0; i < 256; i++) {
        float fi = float(i);
        float fy = floor(fi * 0.0625);
        float fx = fi - fy * 16.0;
        vec2 p = vec2(fract((fx + fract(fy * 0.618) + 0.25) * 0.0625), (fy + 0.5) * 0.0625);
        vec3 c = az_pre(HOOKED_tex(p).rgb);
        acc += min(dot(c, vec3(0.299, 0.587, 0.114)), 0.5);
    }
    float m = acc * (1.0 / 256.0);
    return vec4(m, m, m, 1.0);
}

//!DESC AniZen Lite
//!HOOK OUTPUT
//!BIND HOOKED
//!BIND AZSCENE

// AniZen Lite: un solo paso, sin redes neuronales.
// 1) Aplana el ruido/bloques dentro de las zonas de color (respeta los bordes).
// 2) Afila los bordes: empuja cada pixel hacia el lado oscuro o claro de su entorno
//    (sin pasarse del maximo/minimo local, asi que no hay halos).
// 3) Suaviza los dientes de sierra a lo largo de los bordes y engrosa un poco las lineas.
// 4) Oscurece los contornos y aviva el color con una curva suave.

#define AZ_WIDE @WIDE@
#define AZ_STEEP @STEEP@
#define AZ_DARK_GAIN @DARK@
#define AZ_MAX_DARK @MAXD@
#define AZ_BLACK @BLACK@
#define AZ_THICK @THICK@
#define AZ_AA @AA@
#define AZ_AA_AMOUNT @AAAMT@
#define AZ_FLATTEN @FLAT@
#define AZ_VIBRANCE @SAT@
#define AZ_CONTRAST @CON@
#define AZ_NIGHT @NIGHT@

// Color: lo que antes hacia el panel (saturacion y contraste), pero aqui sin recortar de golpe:
// los tonos que se pasaban del limite se comprimen suavemente, asi conservan su gradacion.
#define AZ_SATK @SATK@
#define AZ_GAIN @GAIN@
#define AZ_HEAD @HEAD@

vec3 az_pre(vec3 c) {
    float y = dot(c, vec3(0.2126, 0.7152, 0.0722));
    vec3 v = (vec3(y) + AZ_SATK * (c - vec3(y))) * AZ_GAIN;
    float top = mix(AZ_GAIN, AZ_HEAD, smoothstep(0.15, 0.55, max(v.r, max(v.g, v.b)) - min(v.r, min(v.g, v.b))));
    if (top < 1.0001) return clamp(v, 0.0, 1.0);
    float w = top - 0.8;
    float a = (0.6 - 2.0 * w) / (w * w);
    float b = (-1.0 - 2.0 * a * w) / (3.0 * w * w);
    vec3 x = clamp(v - vec3(0.8), 0.0, w);
    vec3 o = min(v, vec3(0.8)) + x + a * x * x + b * x * x * x;
    return clamp(o, 0.0, 1.0);
}

float az_luma(vec3 c) {
    return dot(c, vec3(0.299, 0.587, 0.114));
}

vec4 hook() {
    // Que tan oscura es la escena (0 = de dia, 1 = noche cerrada).
    float scene = AZSCENE_tex(vec2(0.5)).r;
    float dark = 1.0 - smoothstep(0.06, 0.30, scene);

    vec4 c0 = HOOKED_tex(HOOKED_pos);
    c0.rgb = az_pre(c0.rgb);
    vec3 cn = az_pre(HOOKED_texOff(vec2(0.0, -1.0)).rgb);
    vec3 cs = az_pre(HOOKED_texOff(vec2(0.0, 1.0)).rgb);
    vec3 ce = az_pre(HOOKED_texOff(vec2(1.0, 0.0)).rgb);
    vec3 cw = az_pre(HOOKED_texOff(vec2(-1.0, 0.0)).rgb);

    float lc = az_luma(c0.rgb);
    float ln = az_luma(cn);
    float ls = az_luma(cs);
    float le = az_luma(ce);
    float lw = az_luma(cw);

    // 1) Suavizado que respeta bordes: solo mezcla vecinos parecidos.
    float wn = 1.0 - smoothstep(0.015, 0.07, abs(ln - lc));
    float ws = 1.0 - smoothstep(0.015, 0.07, abs(ls - lc));
    float we = 1.0 - smoothstep(0.015, 0.07, abs(le - lc));
    float ww = 1.0 - smoothstep(0.015, 0.07, abs(lw - lc));
    vec3 smoothc = (c0.rgb + wn * cn + ws * cs + we * ce + ww * cw) / (1.0 + wn + ws + we + ww);
    vec3 rgb = mix(c0.rgb, smoothc, AZ_FLATTEN);

#if AZ_AA
    // Antidientes de sierra: promedia a lo largo del borde (nunca a traves de el).
    vec2 grad = vec2(le - lw, ls - ln);
    float glen = length(grad);
    vec2 tdir = vec2(-grad.y, grad.x) / max(glen, 0.001);
    float edgeAmt = smoothstep(0.03, 0.12, glen);
    vec3 ta = az_pre(HOOKED_texOff(tdir * 1.5).rgb);
    vec3 tb = az_pre(HOOKED_texOff(tdir * -1.5).rgb);
    vec3 along = (2.0 * rgb + ta + tb) * 0.25;
    rgb = mix(rgb, along, AZ_AA_AMOUNT * edgeAmt);
#endif

    float lf = az_luma(rgb);

    // Entorno: minimo, maximo y media.
    float mn = min(min(min(ln, ls), min(le, lw)), lf);
    float mx = max(max(max(ln, ls), max(le, lw)), lf);
    float avg = (ln + ls + le + lw) * 0.25;
#if AZ_WIDE
    float l2n = az_luma(az_pre(HOOKED_texOff(vec2(0.0, -2.0)).rgb));
    float l2s = az_luma(az_pre(HOOKED_texOff(vec2(0.0, 2.0)).rgb));
    float l2e = az_luma(az_pre(HOOKED_texOff(vec2(2.0, 0.0)).rgb));
    float l2w = az_luma(az_pre(HOOKED_texOff(vec2(-2.0, 0.0)).rgb));
    mn = min(mn, min(min(l2n, l2s), min(l2e, l2w)));
    mx = max(mx, max(max(l2n, l2s), max(l2e, l2w)));
    // En lineas gruesas el entorno cercano tambien es oscuro: usa el mas claro.
    avg = max(avg, (l2n + l2s + l2e + l2w) * 0.25);
#endif
    float range = mx - mn;

    // Grosor: un pixel pegado a una linea oscura se acerca a ella (la linea se ensancha).
    float nearMin = min(min(ln, ls), min(le, lw));
    float lt = lf - AZ_THICK * smoothstep(0.10, 0.30, lf - nearMin) * max(lf - nearMin, 0.0);

    // 2) Afilado acotado: curva S sobre la posicion del pixel dentro de [mn, mx].
    float s = (lt - mn) / max(range, 0.001);
    float gate = smoothstep(0.05, 0.18, range);
    float steep = smoothstep(0.22, 0.78, s);
    float target = mn + mix(s, steep, AZ_STEEP * gate) * range;

    // 3) Contornos mas oscuros: los pixeles mas oscuros que su entorno bajan un poco mas.
    float d = min(target - avg, 0.0);
    d *= smoothstep(0.012, 0.045, abs(d));
    target = max(target + max(d * AZ_DARK_GAIN, -AZ_MAX_DARK), 0.0);

    // Lineas bien negras: lo que queda claramente mas oscuro que su entorno baja hacia el negro.
    target *= 1.0 - AZ_BLACK * smoothstep(0.10, 0.30, avg - target);

    // De noche no oscurezcas de mas lo que ya es oscuro (evita aros negros en estrellas y puntos en el pasto).
    target = max(target, lf * (0.75 * dark));

    if (target < lf) {
        rgb = rgb * (target / max(lf, 0.0005));
    } else {
        rgb = rgb + (target - lf);
    }

    // Vibrance: sube mas la saturacion de los colores apagados.
    float lum = az_luma(rgb);
    float sat = max(rgb.r, max(rgb.g, rgb.b)) - min(rgb.r, min(rgb.g, rgb.b));
    rgb = mix(vec3(lum), rgb, 1.0 + AZ_VIBRANCE * (1.0 - sat));
    rgb = clamp(rgb, 0.0, 1.0);

    // Curva S suave para el contraste. En escenas oscuras no toca las sombras.
    vec3 curve = rgb * rgb * (3.0 - 2.0 * rgb);
    float cwt = mix(1.0, smoothstep(0.12, 0.45, lum), dark);
    rgb = mix(rgb, curve, AZ_CONTRAST * cwt);

    // Noche: levanta las sombras (el negro puro sigue siendo negro) segun lo oscura que sea la escena.
    // Los colores muy saturados (azul) se levantan menos y sin recorte plano.
    float mxc = max(rgb.r, max(rgb.g, rgb.b));
    float ll = mix(az_luma(rgb), mxc, 0.5);
    float w = 1.0 - ll;
    float inc = mxc * AZ_NIGHT * dark * w * w * w;
    float room = max(0.95 - mxc, 0.0001);
    inc = inc / (1.0 + inc / room);
    rgb *= 1.0 + inc / max(mxc, 0.001);

    return vec4(rgb, c0.a);
}
"""
    }

    // Shader quality levels
    enum class Quality(val suffix: String) {
        FAST("S"),
        BALANCED("M"),
        HIGH("L")
    }

    // Anime4K modes
    enum class Mode {
        OFF,
        LITE, // AniZen Lite: un solo paso, muy ligero
        A,
        B,
        C,
        A_PLUS,
        B_PLUS,
        C_PLUS
    }

    private var shaderDir: File? = null
    private var isInitialized = false

    /**
     * Initialize: copy shaders from assets to internal storage
     * This must be called and complete successfully before using getShaderChain()
     */
    fun initialize(): Boolean {
        if (isInitialized) {
            return true
        }

        return try {
            // Create shader directory
            shaderDir = File(context.filesDir, SHADER_DIR)
            if (!shaderDir!!.exists()) {
                val created = shaderDir!!.mkdirs()
                if (!created) {
                    return false
                }
            }

            // List and copy all shader files from assets
            val shaderFiles = context.assets.list(SHADER_DIR) ?: emptyArray()

            for (fileName in shaderFiles) {
                if (fileName.endsWith(".glsl")) {
                    copyShaderFromAssets(fileName)
                }
            }

            writeLiteShaders()

            isInitialized = true
            true
        } catch (e: Exception) {
            isInitialized = false
            false
        }
    }

    /**
     * Genera los 3 niveles de AniZen Lite. Siempre se reescriben, asi cualquier ajuste
     * del shader se aplica al actualizar la app (los de Anime4K si se saltan si ya existen).
     */
    private fun writeLiteShaders() {
        for (q in Quality.entries) {
            try {
                var text = LITE_TEMPLATE.trimStart('\n')
                val values = liteParams(q)
                val names = arrayOf(
                    "@WIDE@", "@STEEP@", "@DARK@", "@MAXD@", "@BLACK@", "@THICK@",
                    "@AA@", "@AAAMT@", "@FLAT@", "@SAT@", "@CON@", "@NIGHT@",
                    "@SATK@", "@GAIN@", "@HEAD@",
                )
                for (i in names.indices) {
                    text = text.replace(names[i], values[i])
                }
                File(shaderDir, liteFileName(q)).writeText(text)
            } catch (e: Exception) {
                // Si falla, el modo Lite simplemente no se activa.
            }
        }
    }

    private fun copyShaderFromAssets(fileName: String): Boolean {
        val destFile = File(shaderDir, fileName)

        // Skip if file already exists and is valid
        if (destFile.exists() && destFile.length() > 0) {
            return false
        }

        return try {
            context.assets.open("$SHADER_DIR/$fileName").use { input ->
                FileOutputStream(destFile).use { output ->
                    input.copyTo(output)
                }
            }
            true
        } catch (e: Exception) {
            false
        }
    }

    /**
     * Get shader chain for the specified mode and quality
     * Returns empty string if mode is OFF or initialization failed
     */
    fun getShaderChain(mode: Mode, quality: Quality): String {
        if (mode == Mode.OFF) {
            return ""
        }

        if (!isInitialized) {
            initialize() // Try to initialize if not yet done
        }

        if (shaderDir == null || !shaderDir!!.exists()) {
            return ""
        }

        // AniZen Lite: un solo archivo, sin Clamp_Highlights ni redes neuronales
        if (mode == Mode.LITE) {
            val lite = File(shaderDir, liteFileName(quality))
            return if (lite.exists() && lite.length() > 0) lite.absolutePath else ""
        }

        val shaders = mutableListOf<String>()
        val q = quality.suffix

        // Always add Clamp_Highlights (prevent ringing)
        shaders.add(getShaderPath("Anime4K_Clamp_Highlights.glsl"))

        // Add shaders based on mode
        when (mode) {
            Mode.A -> {
                // Mode A: Restore -> Upscale -> Upscale
                shaders.add(getShaderPath("Anime4K_Restore_CNN_$q.glsl"))
                shaders.add(getShaderPath("Anime4K_Upscale_CNN_x2_$q.glsl"))
                shaders.add(getShaderPath("Anime4K_AutoDownscalePre_x2.glsl"))
                shaders.add(getShaderPath("Anime4K_Upscale_CNN_x2_$q.glsl"))
            }
            Mode.B -> {
                // Mode B: Restore_Soft -> Upscale -> Upscale
                shaders.add(getShaderPath("Anime4K_Restore_CNN_Soft_$q.glsl"))
                shaders.add(getShaderPath("Anime4K_Upscale_CNN_x2_$q.glsl"))
                shaders.add(getShaderPath("Anime4K_AutoDownscalePre_x2.glsl"))
                shaders.add(getShaderPath("Anime4K_Upscale_CNN_x2_$q.glsl"))
            }
            Mode.C -> {
                // Mode C: Upscale_Denoise -> Upscale
                shaders.add(getShaderPath("Anime4K_Upscale_Denoise_CNN_x2_$q.glsl"))
                shaders.add(getShaderPath("Anime4K_AutoDownscalePre_x2.glsl"))
                shaders.add(getShaderPath("Anime4K_Upscale_CNN_x2_$q.glsl"))
            }
            Mode.A_PLUS -> {
                // Mode A+A: Restore -> Upscale -> Restore -> Upscale
                shaders.add(getShaderPath("Anime4K_Restore_CNN_$q.glsl"))
                shaders.add(getShaderPath("Anime4K_Upscale_CNN_x2_$q.glsl"))
                shaders.add(getShaderPath("Anime4K_AutoDownscalePre_x2.glsl"))
                shaders.add(getShaderPath("Anime4K_Restore_CNN_$q.glsl"))
                shaders.add(getShaderPath("Anime4K_Upscale_CNN_x2_$q.glsl"))
            }
            Mode.B_PLUS -> {
                // Mode B+B: Restore_Soft -> Upscale -> Restore_Soft -> Upscale
                shaders.add(getShaderPath("Anime4K_Restore_CNN_Soft_$q.glsl"))
                shaders.add(getShaderPath("Anime4K_Upscale_CNN_x2_$q.glsl"))
                shaders.add(getShaderPath("Anime4K_AutoDownscalePre_x2.glsl"))
                shaders.add(getShaderPath("Anime4K_Restore_CNN_Soft_$q.glsl"))
                shaders.add(getShaderPath("Anime4K_Upscale_CNN_x2_$q.glsl"))
            }
            Mode.C_PLUS -> {
                // Mode C+A: Upscale_Denoise -> Restore -> Upscale
                shaders.add(getShaderPath("Anime4K_Upscale_Denoise_CNN_x2_$q.glsl"))
                shaders.add(getShaderPath("Anime4K_AutoDownscalePre_x2.glsl"))
                shaders.add(getShaderPath("Anime4K_Restore_CNN_$q.glsl"))
                shaders.add(getShaderPath("Anime4K_Upscale_CNN_x2_$q.glsl"))
            }
            Mode.OFF, Mode.LITE -> {}
        }

        // Validate that all shader files exist
        val missingShaders = shaders.filter { path ->
            !File(path).exists()
        }

        if (missingShaders.isNotEmpty()) {
            return ""
        }

        // Join with colon separator
        return shaders.joinToString(":")
    }

    private fun getShaderPath(fileName: String): String {
        return File(shaderDir, fileName).absolutePath
    }
}
