package com.smartnotes.engine.math

import com.smartnotes.engine.model.BoundingBox
import com.smartnotes.engine.model.VectorStroke
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.roundToLong
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

data class PlotSamplePoint(val x: Double, val y: Double)

data class OfflinePlot2D(
    val expression: String,
    val samples: List<PlotSamplePoint>,
    val xMin: Double,
    val xMax: Double,
)

data class MathEvalLineResult(
    val input: String,
    val variableName: String? = null,
    val numericValue: Double? = null,
    val unit: String? = null,
    val formattedResult: String,
    val plot: OfflinePlot2D? = null,
    val isError: Boolean = false,
)

data class MathEvaluationSummary(
    val lineResults: List<MathEvalLineResult>,
    val finalVariables: Map<String, Double>,
    val latestDisplayAnswer: String?,
    val latestPlot: OfflinePlot2D?,
)

private enum class UnitDimension { LENGTH_M, MASS_KG, ACCEL_MS2, FORCE_N, TEMP_C }

private data class UnitSpec(
    val symbol: String,
    val dimension: UnitDimension,
    val toBaseFactor: Double,
)

/**
 * 100% Offline Kotlin Math Notes Engine (Shunting-Yard / RPN parser):
 * - Supports +, -, *, /, ^, %, parentheses, sqrt, sin, cos, tan, log, ln, abs, pi, e
 * - Persistent variables across lines on a page (modifying upstream vars recalculates downstream formulas)
 * - Built-in mixed unit conversions (mm, cm, m, km, inch, ft, kg, g, lb, °C, °F, m/s^2, N)
 * - Instant local 2D function plotting (y = x^2 - 4, f(x) = sin(x) * 2)
 */
object OfflineMathEvaluator {

    private val UNITS: Map<String, UnitSpec> = mapOf(
        "mm" to UnitSpec("mm", UnitDimension.LENGTH_M, 0.001),
        "cm" to UnitSpec("cm", UnitDimension.LENGTH_M, 0.01),
        "m" to UnitSpec("m", UnitDimension.LENGTH_M, 1.0),
        "km" to UnitSpec("km", UnitDimension.LENGTH_M, 1000.0),
        "inch" to UnitSpec("inch", UnitDimension.LENGTH_M, 0.0254),
        "in" to UnitSpec("in", UnitDimension.LENGTH_M, 0.0254),
        "ft" to UnitSpec("ft", UnitDimension.LENGTH_M, 0.3048),
        "g" to UnitSpec("g", UnitDimension.MASS_KG, 0.001),
        "kg" to UnitSpec("kg", UnitDimension.MASS_KG, 1.0),
        "lb" to UnitSpec("lb", UnitDimension.MASS_KG, 0.45359237),
        "m/s^2" to UnitSpec("m/s^2", UnitDimension.ACCEL_MS2, 1.0),
        "n" to UnitSpec("N", UnitDimension.FORCE_N, 1.0),
        "°c" to UnitSpec("°C", UnitDimension.TEMP_C, 1.0),
        "c" to UnitSpec("°C", UnitDimension.TEMP_C, 1.0),
        "°f" to UnitSpec("°F", UnitDimension.TEMP_C, 1.0),
        "f" to UnitSpec("°F", UnitDimension.TEMP_C, 1.0),
    )

    private val FUNC_RE = Regex("""^(?:y|f\s*\(\s*x\s*\))\s*=\s*(.+)$""", RegexOption.IGNORE_CASE)
    private val ASSIGN_RE = Regex("""^([a-zA-Z_]\w*)\s*=\s*(.+)$""")
    private val TEMP_CONVERT_RE = Regex(
        """^(-?\d+(?:\.\d+)?)\s*(°?[cf])\s*(?:->|to|in)\s*(°?[cf])$""",
        RegexOption.IGNORE_CASE,
    )

    fun evaluateScript(
        rawText: String,
        xMin: Double = -8.0,
        xMax: Double = 8.0,
        plotSamples: Int = 121,
    ): MathEvaluationSummary {
        val numericVars = LinkedHashMap<String, Double>()
        val varUnits = LinkedHashMap<String, UnitSpec>()
        val results = mutableListOf<MathEvalLineResult>()
        var latestAnswer: String? = null
        var latestPlot: OfflinePlot2D? = null

        for (rawLine in rawText.lines()) {
            val line = rawLine.trim()
            if (line.isEmpty()) continue

            // 1. 2D Function plot check: y = x^2 - 4 or f(x) = ...
            val noTrailingEq = line.removeSuffix("=").trim()
            val fnMatch = FUNC_RE.matchEntire(noTrailingEq)
            if (fnMatch != null && fnMatch.groupValues[1].contains(Regex("""(?<![a-zA-Z_])x(?![a-zA-Z_])"""))) {
                val rhs = fnMatch.groupValues[1].trim()
                val plot = sampleFunction2D(rhs, numericVars, xMin, xMax, plotSamples)
                if (plot != null) {
                    latestPlot = plot
                    latestAnswer = "Plot($rhs)"
                    results += MathEvalLineResult(
                        input = line,
                        formattedResult = "Plot 2D: y = $rhs",
                        plot = plot,
                    )
                    continue
                }
            }

            // 2. Expression ending with '=' OR direct standalone calculation
            val isExplicitEval = line.endsWith("=")
            val body = if (isExplicitEval) line.dropLast(1).trim() else line

            // Temperature conversion: 100 °C -> °F
            val tm = TEMP_CONVERT_RE.matchEntire(body)
            if (tm != null) {
                val v = tm.groupValues[1].toDouble()
                val from = tm.groupValues[2].lowercase().removePrefix("°")
                val to = tm.groupValues[3].lowercase().removePrefix("°")
                val converted = when {
                    from == "c" && to == "f" -> v * 9.0 / 5.0 + 32.0
                    from == "f" && to == "c" -> (v - 32.0) * 5.0 / 9.0
                    else -> v
                }
                val unitLabel = if (to == "f") "°F" else "°C"
                val fmt = "${formatNumber(converted)} $unitLabel"
                latestAnswer = fmt
                results += MathEvalLineResult(line, numericValue = converted, unit = unitLabel, formattedResult = fmt)
                continue
            }

            val assignMatch = ASSIGN_RE.matchEntire(body)
            val targetVar = assignMatch?.groupValues?.get(1)
            val exprBody = assignMatch?.groupValues?.get(2)?.trim() ?: body

            // 3. Try mixed-unit expression (e.g., "120 mm + 4.5 inch" or "2.5 kg" or "m * a")
            val unitEval = tryEvaluateUnits(exprBody, numericVars, varUnits)
            if (unitEval != null) {
                val (value, unitSpec) = unitEval
                if (targetVar != null) {
                    numericVars[targetVar] = value
                    varUnits[targetVar] = unitSpec
                }
                val fmt = "${formatNumber(value)} ${unitSpec.symbol}"
                if (isExplicitEval || targetVar == null) latestAnswer = fmt
                results += MathEvalLineResult(
                    input = line,
                    variableName = targetVar,
                    numericValue = value,
                    unit = unitSpec.symbol,
                    formattedResult = if (targetVar != null && !isExplicitEval) "$targetVar = $fmt" else fmt,
                )
                continue
            }

            // 4. General mathematical expression via Shunting-Yard AST evaluator
            try {
                val evaluated = evaluateExpression(exprBody, numericVars)
                if (targetVar != null) {
                    numericVars[targetVar] = evaluated
                    varUnits.remove(targetVar)
                }
                val fmt = formatNumber(evaluated)
                if (isExplicitEval || targetVar == null) latestAnswer = fmt
                results += MathEvalLineResult(
                    input = line,
                    variableName = targetVar,
                    numericValue = evaluated,
                    formattedResult = if (targetVar != null && !isExplicitEval) "$targetVar = $fmt" else fmt,
                )
            } catch (e: Exception) {
                results += MathEvalLineResult(
                    input = line,
                    formattedResult = "Eroare: ${e.message ?: "expresie invalidă"}",
                    isError = true,
                )
            }
        }

        return MathEvaluationSummary(
            lineResults = results,
            finalVariables = numericVars,
            latestDisplayAnswer = latestAnswer,
            latestPlot = latestPlot,
        )
    }

    fun sampleFunction2D(
        rhs: String,
        vars: Map<String, Double> = emptyMap(),
        xMin: Double = -8.0,
        xMax: Double = 8.0,
        samples: Int = 121,
    ): OfflinePlot2D? {
        val pts = ArrayList<PlotSamplePoint>(samples)
        val env = HashMap(vars)
        val step = (xMax - xMin) / (samples - 1).coerceAtLeast(1)
        for (i in 0 until samples) {
            val xv = xMin + i * step
            env["x"] = xv
            try {
                val yv = evaluateExpression(rhs, env)
                if (yv.isFinite()) pts += PlotSamplePoint(xv, yv)
            } catch (_: Exception) {
                // Skip domain discontinuities (e.g. sqrt(-1) or 1/0)
            }
        }
        return if (pts.size >= 2) OfflinePlot2D(rhs, pts, xMin, xMax) else null
    }

    private fun tryEvaluateUnits(
        expr: String,
        numericVars: Map<String, Double>,
        varUnits: Map<String, UnitSpec>,
    ): Pair<Double, UnitSpec>? {
        val trimmed = expr.trim()

        // Case A: Single literal quantity like "2.5 kg" or "9.81 m/s^2"
        val singleMatch = Regex("""^(-?\d+(?:\.\d+)?)\s*([a-zA-Z°]+(?:/[a-zA-Z]+\^\d+)?)$""").matchEntire(trimmed)
        if (singleMatch != null) {
            val v = singleMatch.groupValues[1].toDouble()
            val u = UNITS[singleMatch.groupValues[2].lowercase()] ?: return null
            return v to u
        }

        // Case B: Addition/subtraction of mixed compatible units (e.g., "120 mm + 4.5 inch")
        if (trimmed.contains('+') || trimmed.drop(1).contains('-')) {
            val terms = Regex("""([+-]?)\s*(\d+(?:\.\d+)?)\s*([a-zA-Z°]+)""").findAll(trimmed).toList()
            val rebuilt = terms.joinToString("") { it.value }.replace(" ", "")
            if (terms.size >= 2 && rebuilt.length >= trimmed.replace(" ", "").length - 1) {
                val firstUnit = UNITS[terms.first().groupValues[3].lowercase()] ?: return null
                var baseSum = 0.0
                for (t in terms) {
                    val sign = if (t.groupValues[1] == "-") -1.0 else 1.0
                    val mag = t.groupValues[2].toDouble()
                    val u = UNITS[t.groupValues[3].lowercase()] ?: return null
                    if (u.dimension != firstUnit.dimension) return null
                    baseSum += sign * mag * u.toBaseFactor
                }
                return (baseSum / firstUnit.toBaseFactor) to firstUnit
            }
        }

        // Case C: Physics multiplication F = m * a (mass * accel -> Newtons)
        val mulVars = Regex("""^([a-zA-Z_]\w*)\s*\*\s*([a-zA-Z_]\w*)$""").matchEntire(trimmed)
        if (mulVars != null) {
            val u1 = varUnits[mulVars.groupValues[1]]
            val u2 = varUnits[mulVars.groupValues[2]]
            val v1 = numericVars[mulVars.groupValues[1]]
            val v2 = numericVars[mulVars.groupValues[2]]
            if (u1 != null && u2 != null && v1 != null && v2 != null) {
                val dims = setOf(u1.dimension, u2.dimension)
                if (dims == setOf(UnitDimension.MASS_KG, UnitDimension.ACCEL_MS2)) {
                    val newtons = (v1 * u1.toBaseFactor) * (v2 * u2.toBaseFactor)
                    return newtons to UNITS["n"]!!
                }
            }
        }

        return null
    }

    /**
     * Full Shunting-Yard infix -> RPN evaluator with functions, constants, unary minus, and implicit multiplication.
     */
    fun evaluateExpression(rawExpr: String, variables: Map<String, Double> = emptyMap()): Double {
        val tokens = tokenize(rawExpr)
        if (tokens.isEmpty()) throw IllegalArgumentException("Expresie goală")
        val rpn = toRpn(tokens)
        return evalRpn(rpn, variables)
    }

    private sealed interface Token {
        data class Num(val value: Double) : Token
        data class Ident(val name: String) : Token
        data class Op(val symbol: String, val precedence: Int, val rightAssoc: Boolean = false, val unary: Boolean = false) : Token
        data object LParen : Token
        data object RParen : Token
    }

    private val FUNCTIONS = setOf("sqrt", "sin", "cos", "tan", "log", "ln", "abs")

    private fun tokenize(input: String): List<Token> {
        val s = input.replace("×", "*").replace("÷", "/").replace("−", "-").replace("²", "^2").replace("³", "^3")
        val raw = mutableListOf<Token>()
        var i = 0
        while (i < s.length) {
            val c = s[i]
            when {
                c.isWhitespace() -> i++
                c.isDigit() || c == '.' -> {
                    val start = i
                    while (i < s.length && (s[i].isDigit() || s[i] == '.')) i++
                    raw += Token.Num(s.substring(start, i).toDouble())
                }
                c.isLetter() || c == '_' -> {
                    val start = i
                    while (i < s.length && (s[i].isLetterOrDigit() || s[i] == '_')) i++
                    raw += Token.Ident(s.substring(start, i))
                }
                c == '(' -> { raw += Token.LParen; i++ }
                c == ')' -> { raw += Token.RParen; i++ }
                c == '+' -> { raw += Token.Op("+", 1); i++ }
                c == '-' -> {
                    val prev = raw.lastOrNull()
                    val isUnary = prev == null || prev is Token.Op || prev is Token.LParen
                    raw += if (isUnary) Token.Op("u-", 4, rightAssoc = true, unary = true) else Token.Op("-", 1)
                    i++
                }
                c == '*' -> { raw += Token.Op("*", 2); i++ }
                c == '/' -> { raw += Token.Op("/", 2); i++ }
                c == '%' -> { raw += Token.Op("%", 2); i++ }
                c == '^' -> { raw += Token.Op("^", 3, rightAssoc = true); i++ }
                else -> throw IllegalArgumentException("Caracter necunoscut: '$c'")
            }
        }

        // Insert implicit multiplication: e.g. 2x -> 2 * x, 2(x+1) -> 2 * (x+1), )x -> ) * x
        val out = mutableListOf<Token>()
        for (tok in raw) {
            val prev = out.lastOrNull()
            val needsImplicitMul = when {
                prev is Token.Num && (tok is Token.Ident || tok is Token.LParen) -> true
                prev is Token.RParen && (tok is Token.Num || tok is Token.Ident || tok is Token.LParen) -> true
                prev is Token.Ident && prev.name.lowercase() !in FUNCTIONS && tok is Token.LParen -> true
                else -> false
            }
            if (needsImplicitMul) out += Token.Op("*", 2)
            out += tok
        }
        return out
    }

    private fun toRpn(tokens: List<Token>): List<Token> {
        val output = mutableListOf<Token>()
        val stack = ArrayDeque<Token>()
        for (tok in tokens) {
            when (tok) {
                is Token.Num -> output += tok
                is Token.Ident -> {
                    if (tok.name.lowercase() in FUNCTIONS) stack.addLast(tok) else output += tok
                }
                is Token.Op -> {
                    while (stack.isNotEmpty()) {
                        val top = stack.last()
                        if (top is Token.Op && ((tok.rightAssoc && tok.precedence < top.precedence) || (!tok.rightAssoc && tok.precedence <= top.precedence))) {
                            output += stack.removeLast()
                        } else if (top is Token.Ident) {
                            output += stack.removeLast()
                        } else {
                            break
                        }
                    }
                    stack.addLast(tok)
                }
                Token.LParen -> stack.addLast(tok)
                Token.RParen -> {
                    while (stack.isNotEmpty() && stack.last() != Token.LParen) {
                        output += stack.removeLast()
                    }
                    if (stack.isEmpty()) throw IllegalArgumentException("Paranteze neechilibrate")
                    stack.removeLast() // pop '('
                    if (stack.lastOrNull() is Token.Ident) {
                        output += stack.removeLast()
                    }
                }
            }
        }
        while (stack.isNotEmpty()) {
            val top = stack.removeLast()
            if (top == Token.LParen) throw IllegalArgumentException("Paranteze neechilibrate")
            output += top
        }
        return output
    }

    private fun evalRpn(rpn: List<Token>, vars: Map<String, Double>): Double {
        val st = ArrayDeque<Double>()
        for (tok in rpn) {
            when (tok) {
                is Token.Num -> st.addLast(tok.value)
                is Token.Ident -> {
                    val lower = tok.name.lowercase()
                    when (lower) {
                        "pi" -> st.addLast(PI)
                        "e" -> st.addLast(kotlin.math.E)
                        in FUNCTIONS -> {
                            val a = st.removeLastOrNull() ?: throw IllegalArgumentException("Lipsă argument pentru $lower")
                            st.addLast(
                                when (lower) {
                                    "sqrt" -> sqrt(a)
                                    "sin" -> sin(a)
                                    "cos" -> cos(a)
                                    "tan" -> tan(a)
                                    "log" -> log10(a)
                                    "ln" -> ln(a)
                                    "abs" -> abs(a)
                                    else -> a
                                },
                            )
                        }
                        else -> {
                            val v = vars[tok.name] ?: vars[lower]
                                ?: throw IllegalArgumentException("Variabilă necunoscută: ${tok.name}")
                            st.addLast(v)
                        }
                    }
                }
                is Token.Op -> {
                    if (tok.unary) {
                        val a = st.removeLastOrNull() ?: throw IllegalArgumentException("Operand lipsă")
                        st.addLast(-a)
                    } else {
                        val b = st.removeLastOrNull() ?: throw IllegalArgumentException("Operand lipsă")
                        val a = st.removeLastOrNull() ?: throw IllegalArgumentException("Operand lipsă")
                        st.addLast(
                            when (tok.symbol) {
                                "+" -> a + b
                                "-" -> a - b
                                "*" -> a * b
                                "/" -> if (b == 0.0) throw ArithmeticException("Împărțire la 0") else a / b
                                "%" -> a % b
                                "^" -> a.pow(b)
                                else -> throw IllegalArgumentException("Operator necunoscut: ${tok.symbol}")
                            },
                        )
                    }
                }
                else -> Unit
            }
        }
        if (st.size != 1) throw IllegalArgumentException("Expresie incompletă")
        return st.last()
    }

    fun formatNumber(value: Double): String {
        val rounded = (value * 10_000.0).roundToLong() / 10_000.0
        return if (rounded == rounded.toLong().toDouble()) {
            rounded.toLong().toString()
        } else {
            rounded.toString()
        }
    }

    private val PURE_WORD_RE = Regex("""^[a-zA-Z_\s]+$""")
    private val HAS_DIGIT_RE = Regex("""\d""")
    private val HAS_MATH_OP_RE = Regex("""[+\-*/×÷^%²³()]|(?:\b(?:sqrt|sin|cos|tan|log|ln|abs)\s*\()|(?:->|\bto\b|\bin\b)""", RegexOption.IGNORE_CASE)
    private val IDENT_RE = Regex("""[a-zA-Z_]\w*""")

    /**
     * Checks if ML Kit OCR recognized text ends with '=' (OCR-assisted trigger even when '='
     * was written quickly or in a single stroke), returning the clean expression candidate.
     */
    fun extractOcrTrailingEqualsExpression(rawOcrText: String): String? {
        val trimmed = rawOcrText.trim()
        if (!trimmed.endsWith("=")) return null
        val lhs = trimmed.removeSuffix("=").trim()
        return lhs.takeIf { it.isNotEmpty() }
    }

    /**
     * Strict validation for auto-triggered Math Notes (handwritten '=' detection):
     * - NEVER triggers on single letters ('e', 'f', 't', 'E', 'F') or ordinary words ('el', 'for', etc.)
     * - Requires either:
     *   1) At least one digit + at least one math operator/function/unit-conversion, OR
     *   2) A complete 2D function definition (y = ... or f(x) = ...) whose RHS contains 'x' AND an operator or digit, OR
     *   3) Previously defined page variables combined with a math operator.
     */
    fun isValidAutoMathExpression(
        rawExpression: String,
        knownVariables: Set<String> = emptySet(),
    ): Boolean {
        val trimmed = rawExpression.trim().removeSuffix("=").trim()
        if (trimmed.length < 2) return false

        // Reject single letters or plain alphabetic words without any operator/function call
        if (PURE_WORD_RE.matches(trimmed)) return false

        // 1. Valid function definition: y = x^2 - 4, f(x) = 2x + 1, y = sin(x)
        val fnMatch = FUNC_RE.matchEntire(trimmed)
        if (fnMatch != null) {
            val rhs = fnMatch.groupValues[1].trim()
            val hasX = Regex("""(?<![a-zA-Z_])x(?![a-zA-Z_])""").containsMatchIn(rhs)
            val hasOpOrDigit = HAS_MATH_OP_RE.containsMatchIn(rhs) || HAS_DIGIT_RE.containsMatchIn(rhs)
            return hasX && hasOpOrDigit
        }

        // 2. Temperature conversion: 100 °C -> °F
        if (TEMP_CONVERT_RE.matches(trimmed)) return true

        // 3. Expression with at least one digit AND at least one math operator/function
        if (HAS_DIGIT_RE.containsMatchIn(trimmed) && HAS_MATH_OP_RE.containsMatchIn(trimmed)) {
            return true
        }

        // 4. Expression combining previously defined page variables + a math operator (e.g., m * a, x + y)
        if (knownVariables.isNotEmpty() && HAS_MATH_OP_RE.containsMatchIn(trimmed)) {
            val idents = IDENT_RE.findAll(trimmed).map { it.value }.toList()
            val knownLower = knownVariables.map { it.lowercase() }.toSet()
            if (idents.isNotEmpty() && idents.all { id ->
                    val low = id.lowercase()
                    low in knownLower || low in FUNCTIONS || low == "pi" || low == "e"
                } && idents.any { it.lowercase() in knownLower }
            ) {
                return true
            }
        }

        return false
    }

    /**
     * Formats the text inserted on the canvas for a Math Notes result:
     * - If the user already wrote '=' (or the source expression ends with '='), insert ONLY the value (e.g. "42").
     * - Only prefix "= " if the user calculated a Lasso selection / expression WITHOUT '=' (e.g. "15 + 27").
     */
    fun formatInsertionText(answer: String, sourceEndsWithEquals: Boolean): String {
        val clean = answer.trim().removePrefix("=").trim()
        return if (sourceEndsWithEquals) clean else "= $clean"
    }
}

/**
 * Detects when the two most recent strokes drawn by the user form a handwritten '=' sign
 * (two distinct, nearly-horizontal, parallel, similar-length, non-intersecting bars stacked vertically)
 * and rejects letters like 'e', 'E', 'f', 'F', 't' or ordinary words.
 */
object EqualsSignDetector {

    data class DetectedEquals(
        val equalsBounds: BoundingBox,
        val equationRegionBounds: BoundingBox,
        val resultAnchorX: Float,
        val resultAnchorY: Float,
        val equalsStrokeIds: Set<String> = emptySet(),
    )

    private data class BarMetrics(
        val length: Float,
        val angleDeg: Float,
    )

    fun detectFromRecentStrokes(strokes: List<VectorStroke>): DetectedEquals? {
        if (strokes.size < 2) return null
        val s1 = strokes[strokes.size - 2]
        val s2 = strokes[strokes.size - 1]
        if (s1.strokeId == s2.strokeId) return null

        // Both bars of '=' should be drawn sequentially within a reasonable handwriting window
        if (s1.createdAt > 0L && s2.createdAt > 0L && abs(s2.createdAt - s1.createdAt) > 5500L) {
            return null
        }

        val m1 = measureHorizontalBar(s1) ?: return null
        val m2 = measureHorizontalBar(s2) ?: return null

        // Nearly parallel (angle difference <= 26°)
        if (abs(m1.angleDeg - m2.angleDeg) > 26f) return null

        // Similar lengths (0.35 <= len1/len2 <= 2.80)
        val lenRatio = m1.length / m2.length.coerceAtLeast(1f)
        if (lenRatio < 0.35f || lenRatio > 2.80f) return null

        val w1 = s1.bbox.width.coerceAtLeast(1f)
        val w2 = s2.bbox.width.coerceAtLeast(1f)
        val maxW = maxOf(w1, w2)
        val avgW = (w1 + w2) * 0.5f
        val xOverlap = minOf(s1.bbox.maxX, s2.bbox.maxX) - maxOf(s1.bbox.minX, s2.bbox.minX)

        // X overlap >= 40%
        if (xOverlap < maxW * 0.40f) return null

        // Must be clearly separated vertically and NEVER intersect each other
        val (topBar, bottomBar) = if (s1.bbox.centerY <= s2.bbox.centerY) s1 to s2 else s2 to s1
        if (bottomBar.bbox.minY < topBar.bbox.maxY - 4f) return null
        if (strokesIntersect(s1, s2)) return null

        val yGap = abs(s1.bbox.centerY - s2.bbox.centerY)
        if (yGap < maxOf(3f, avgW * 0.08f) || yGap > maxOf(avgW * 1.45f, 44f)) return null

        val eqBox = s1.bbox.union(s2.bbox)

        // Reject if a nearby prior vertical stem or curved loop actually touches/intersects the bars (e.g. E, F, f, t, e)
        val checkZone = eqBox.expandBy(avgW * 0.20f)
        val priorStrokes = strokes.dropLast(2).takeLast(6)
        for (prior in priorStrokes) {
            if (!prior.bbox.intersects(checkZone)) continue
            val intersectsEitherBar = strokesIntersect(prior, s1) || strokesIntersect(prior, s2)
            val overlapsLeftStem = prior.bbox.height >= eqBox.height * 1.15f &&
                prior.bbox.minX <= eqBox.minX + avgW * 0.35f &&
                prior.bbox.maxX >= eqBox.minX - avgW * 0.25f &&
                prior.bbox.minY <= eqBox.minY + 4f &&
                prior.bbox.maxY >= eqBox.maxY - 4f
            if (intersectsEitherBar || overlapsLeftStem) return null
        }

        // Adaptive vertical row-grouping height based on average handwriting height on the same line
        val nearbySameLine = strokes.dropLast(2).filter {
            it.bbox.maxX <= eqBox.maxX + 20f &&
                it.bbox.minX >= eqBox.minX - 1100f &&
                abs(it.bbox.centerY - eqBox.centerY) <= maxOf(eqBox.height * 4f, 120f)
        }
        val avgStrokeHeight = if (nearbySameLine.isNotEmpty()) {
            nearbySameLine.map { it.bbox.height }.average().toFloat().coerceIn(20f, 160f)
        } else {
            48f
        }
        val bandHalfH = maxOf(eqBox.height * 2.8f, avgStrokeHeight * 1.65f, 72f)
        val eqRegion = BoundingBox(
            minX = eqBox.minX - 1100f,
            minY = eqBox.centerY - bandHalfH,
            maxX = eqBox.minX + 6f,
            maxY = eqBox.centerY + bandHalfH,
        )
        return DetectedEquals(
            equalsBounds = eqBox,
            equationRegionBounds = eqRegion,
            resultAnchorX = eqBox.maxX + 12f,
            resultAnchorY = eqBox.centerY,
            equalsStrokeIds = setOf(s1.strokeId, s2.strokeId),
        )
    }

    /**
     * Collects strokes belonging to the same handwritten row as [anchorStroke] using adaptive vertical tolerance
     * based on the average stroke height on that line (used for OCR trailing-'=' fallback).
     */
    fun collectSameRowStrokes(
        allStrokes: List<VectorStroke>,
        anchorStroke: VectorStroke,
    ): List<VectorStroke> {
        if (allStrokes.isEmpty()) return emptyList()
        val aBox = anchorStroke.bbox
        val coarse = allStrokes.filter { s ->
            s.pageIndex == anchorStroke.pageIndex &&
                s.bbox.minX <= aBox.maxX + 24f &&
                s.bbox.maxX >= aBox.minX - 1100f &&
                abs(s.bbox.centerY - aBox.centerY) <= 130f
        }
        if (coarse.isEmpty()) return emptyList()
        val avgH = coarse.map { it.bbox.height }.average().toFloat().coerceIn(22f, 150f)
        val bandHalfH = maxOf(aBox.height * 2.4f, avgH * 1.65f, 70f)
        return coarse.filter { s ->
            abs(s.bbox.centerY - aBox.centerY) <= bandHalfH
        }.sortedBy { it.bbox.minX }
    }

    private fun measureHorizontalBar(stroke: VectorStroke): BarMetrics? {
        val b = stroke.bbox
        val w = b.width
        val h = b.height.coerceAtLeast(1f)
        if (w !in 10f..180f || (w / h) < 1.65f) return null

        val pts = stroke.points
        if (pts.size < 2) return null
        val p0 = pts.first()
        val pN = pts.last()
        var dx = pN.x - p0.x
        var dy = pN.y - p0.y
        // Normalize direction left-to-right so right-to-left horizontal strokes get the same acute angle
        if (dx < 0f) {
            dx = -dx
            dy = -dy
        }
        val chordLen = hypot(dx, dy)
        if (chordLen < 10f) return null

        val angleDeg = Math.toDegrees(atan2(dy.toDouble(), dx.toDouble())).toFloat()
        if (abs(angleDeg) >= 28f) return null

        // Straightness check: rejects curved letters/loops like 'e', 'c', 's'
        var arcLen = 0f
        for (i in 1 until pts.size) {
            arcLen += hypot(pts[i].x - pts[i - 1].x, pts[i].y - pts[i - 1].y)
        }
        if (arcLen <= 0f || (chordLen / arcLen) < 0.78f) return null

        return BarMetrics(length = chordLen, angleDeg = angleDeg)
    }

    private fun strokesIntersect(a: VectorStroke, b: VectorStroke): Boolean {
        if (!a.bbox.intersects(b.bbox)) return false
        val pa = a.points
        val pb = b.points
        if (pa.size < 2 || pb.size < 2) return false
        val stepA = (pa.size / 16).coerceAtLeast(1)
        val stepB = (pb.size / 16).coerceAtLeast(1)
        var i = 0
        while (i + stepA < pa.size) {
            val a1 = pa[i]; val a2 = pa[i + stepA]
            var j = 0
            while (j + stepB < pb.size) {
                val b1 = pb[j]; val b2 = pb[j + stepB]
                if (segmentsIntersect(a1.x, a1.y, a2.x, a2.y, b1.x, b1.y, b2.x, b2.y)) return true
                j += stepB
            }
            i += stepA
        }
        return false
    }

    private fun segmentsIntersect(
        x1: Float, y1: Float, x2: Float, y2: Float,
        x3: Float, y3: Float, x4: Float, y4: Float,
    ): Boolean {
        fun cross(ax: Float, ay: Float, bx: Float, by: Float, cx: Float, cy: Float): Float =
            (bx - ax) * (cy - ay) - (by - ay) * (cx - ax)

        val d1 = cross(x3, y3, x4, y4, x1, y1)
        val d2 = cross(x3, y3, x4, y4, x2, y2)
        val d3 = cross(x1, y1, x2, y2, x3, y3)
        val d4 = cross(x1, y1, x2, y2, x4, y4)
        return ((d1 > 0 && d2 < 0) || (d1 < 0 && d2 > 0)) &&
            ((d3 > 0 && d4 < 0) || (d3 < 0 && d4 > 0))
    }
}
