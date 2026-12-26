package com.github.epsilon.command.commands

import com.github.epsilon.assets.i18n.EpsilonTranslations
import com.github.epsilon.command.Command
import com.github.epsilon.command.brigadier.CommandBuilder
import com.github.epsilon.command.brigadier.CommandResult.Companion.failure
import com.github.epsilon.command.brigadier.CommandResult.Companion.success
import com.github.epsilon.command.brigadier.argument.greedyString
import com.github.epsilon.command.brigadier.argument.value
import com.github.epsilon.command.brigadier.executeWithResult
import com.github.epsilon.command.brigadier.required
import com.github.epsilon.kernel.MinecraftWrapper.mc
import java.math.BigDecimal
import java.math.RoundingMode
import java.util.*
import kotlin.math.*

object CalcCommand : Command(
    name = "calc",
    aliases = setOf("calculator"),
    usage = "calc <expression>",
    description = "Evaluates a math expression (supports x, y, z, pi, e, stack, shulker, dub)",
    descriptionKey = EpsilonTranslations.Command.DESC_CALC,
    examples = listOf("calc 64 * 27", "calc 3 * shulker + 2 * stack", "calc sqrt(x^2 + z^2)"),
) {
    private const val DECIMALS = 6

    private val CONSTANTS = mapOf(
        "pi" to Math.PI,
        "e" to Math.E,
        "stack" to 64.0,
        "shulker" to 1728.0,
        "dub" to 3456.0,
    )

    override fun CommandBuilder.create() {
        required(greedyString("expression")) { exprArg ->
            executeWithResult {
                val expression = exprArg().value()
                val result = try {
                    evaluate(expression, playerVariables())
                } catch (e: IllegalArgumentException) {
                    return@executeWithResult failure(
                        e.message ?: EpsilonTranslations.Command.CALC_INVALID_EXPRESSION.getTranslatedName()
                    )
                } catch (e: ArithmeticException) {
                    return@executeWithResult failure(
                        e.message ?: EpsilonTranslations.Command.CALC_INVALID_EXPRESSION.getTranslatedName()
                    )
                }

                if (!result.isFinite()) {
                    return@executeWithResult failure(
                        EpsilonTranslations.Command.CALC_NOT_FINITE.getTranslatedName()
                    )
                }
                info("$expression = ${format(result)}")
                success()
            }
        }
    }

    fun evaluate(expression: String, variables: Map<String, Double> = emptyMap()): Double {
        val values = HashMap<String, Double>(CONSTANTS.size + variables.size)
        values.putAll(CONSTANTS)
        for ((k, v) in variables) {
            values[k.lowercase(Locale.ROOT)] = v
        }
        val parser = ExpressionParser(expression, values)
        val result = parser.parseExpression()
        parser.expectEnd()
        return result
    }

    fun format(value: Double): String {
        val rounded = BigDecimal.valueOf(value).setScale(DECIMALS, RoundingMode.HALF_UP)
        if (rounded.signum() == 0) return "0"
        return rounded.stripTrailingZeros().toPlainString()
    }

    private fun playerVariables(): Map<String, Double> {
        val player = mc.player ?: return emptyMap()
        return mapOf("x" to player.x, "y" to player.y, "z" to player.z)
    }

    private class ExpressionParser(
        private val input: String,
        private val variables: Map<String, Double>,
    ) {
        private var pos = 0

        fun parseExpression(): Double {
            var left = parseTerm()
            while (true) {
                skipWhitespace()
                left = when {
                    match('+') -> left + parseTerm()
                    match('-') -> left - parseTerm()
                    else -> return left
                }
            }
        }

        private fun parseTerm(): Double {
            var left = parseUnary()
            while (true) {
                skipWhitespace()
                left = when {
                    match('*') -> left * parseUnary()
                    match('/') -> {
                        val right = parseUnary()
                        if (right == 0.0) throw ArithmeticException("Division by zero")
                        left / right
                    }

                    match('%') -> {
                        val right = parseUnary()
                        if (right == 0.0) throw ArithmeticException("Division by zero")
                        left % right
                    }

                    else -> return left
                }
            }
        }

        private fun parseUnary(): Double {
            skipWhitespace()
            return when {
                match('+') -> parseUnary()
                match('-') -> -parseUnary()
                else -> parsePower()
            }
        }

        private fun parsePower(): Double {
            val base = parsePrimary()
            skipWhitespace()
            return if (match('^')) {
                base.pow(parseUnary())
            } else {
                base
            }
        }

        private fun parsePrimary(): Double {
            skipWhitespace()
            if (pos >= input.length) {
                throw IllegalArgumentException("Unexpected end of expression")
            }

            if (match('(')) {
                val value = parseExpression()
                skipWhitespace()
                if (!match(')')) {
                    throw IllegalArgumentException("Expected ')' at position $pos")
                }
                return value
            }

            val ch = input[pos]
            if (ch.isDigit() || ch == '.') {
                return parseNumber()
            }
            if (ch.isLetter() || ch == '_') {
                val ident = parseIdentifier()
                skipWhitespace()
                if (match('(')) {
                    return parseFunctionCall(ident)
                }
                return variables[ident]
                    ?: throw IllegalArgumentException("Unknown variable: $ident")
            }

            throw IllegalArgumentException("Unexpected character '$ch' at position $pos")
        }

        private fun parseNumber(): Double {
            val start = pos
            var hasDot = false
            while (pos < input.length) {
                val c = input[pos]
                if (c.isDigit()) {
                    pos++
                } else if (c == '.' && !hasDot) {
                    hasDot = true
                    pos++
                } else {
                    break
                }
            }
            if (pos < input.length && (input[pos] == 'e' || input[pos] == 'E')) {
                val expStart = pos
                pos++
                if (pos < input.length && (input[pos] == '+' || input[pos] == '-')) {
                    pos++
                }
                val digitsStart = pos
                while (pos < input.length && input[pos].isDigit()) {
                    pos++
                }
                if (pos == digitsStart) {
                    pos = expStart
                }
            }
            val token = input.substring(start, pos)
            return token.toDoubleOrNull()
                ?: throw IllegalArgumentException("Invalid number: $token")
        }

        private fun parseIdentifier(): String {
            val start = pos
            while (pos < input.length && (input[pos].isLetterOrDigit() || input[pos] == '_')) {
                pos++
            }
            return input.substring(start, pos).lowercase(Locale.ROOT)
        }

        private fun parseFunctionCall(name: String): Double {
            val args = ArrayList<Double>()
            skipWhitespace()
            if (!match(')')) {
                while (true) {
                    args.add(parseExpression())
                    skipWhitespace()
                    if (match(',')) continue
                    if (match(')')) break
                    throw IllegalArgumentException("Expected ',' or ')' at position $pos")
                }
            }
            return evaluateFunction(name, args)
        }

        private fun evaluateFunction(name: String, args: List<Double>): Double {
            return when (name) {
                "abs" -> requireArgs(name, args, 1) { abs(it[0]) }
                "sqrt" -> requireArgs(name, args, 1) { sqrt(it[0]) }
                "sin" -> requireArgs(name, args, 1) { sin(it[0]) }
                "cos" -> requireArgs(name, args, 1) { cos(it[0]) }
                "tan" -> requireArgs(name, args, 1) { tan(it[0]) }
                "floor" -> requireArgs(name, args, 1) { floor(it[0]) }
                "ceil" -> requireArgs(name, args, 1) { ceil(it[0]) }
                "round" -> requireArgs(name, args, 1) { it[0].roundToLong().toDouble() }
                "ln" -> requireArgs(name, args, 1) { ln(it[0]) }
                "log", "log10" -> requireArgs(name, args, 1) { log10(it[0]) }
                "min" -> requireArgs(name, args, 2) { min(it[0], it[1]) }
                "max" -> requireArgs(name, args, 2) { max(it[0], it[1]) }
                "pow" -> requireArgs(name, args, 2) { it[0].pow(it[1]) }
                else -> throw IllegalArgumentException("Unknown function: $name")
            }
        }

        private inline fun requireArgs(
            name: String,
            args: List<Double>,
            expected: Int,
            block: (List<Double>) -> Double
        ): Double {
            if (args.size != expected) {
                throw IllegalArgumentException("Function '$name' expects $expected argument(s), got ${args.size}")
            }
            return block(args)
        }

        fun expectEnd() {
            skipWhitespace()
            if (pos < input.length) {
                throw IllegalArgumentException("Unexpected token '${input.substring(pos)}' at position $pos")
            }
        }

        private fun skipWhitespace() {
            while (pos < input.length && input[pos].isWhitespace()) {
                pos++
            }
        }

        private fun match(expected: Char): Boolean {
            if (pos < input.length && input[pos] == expected) {
                pos++
                return true
            }
            return false
        }
    }
}
