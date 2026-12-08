package com.kix.cpp

import android.graphics.Color
import android.text.Spannable
import android.text.style.ForegroundColorSpan
import java.util.regex.Pattern

class SyntaxHighlighter {
    private data class Rule(val pattern: Pattern, val color: Int)

    private val rules = listOf(
        Rule(Pattern.compile("//[^\\n]*|/\\*[\\s\\S]*?\\*/"), Color.rgb(118, 150, 132)),
        Rule(Pattern.compile("\"(?:\\\\.|[^\"\\\\])*\"|'(?:\\\\.|[^'\\\\])*'"), Color.rgb(225, 173, 119)),
        Rule(Pattern.compile("#\\s*[a-zA-Z_][a-zA-Z_0-9]*"), Color.rgb(198, 145, 255)),
        Rule(
            Pattern.compile("\\b(alignas|alignof|auto|bool|break|case|catch|char|class|const|constexpr|continue|default|delete|do|double|else|enum|explicit|extern|false|float|for|friend|if|inline|int|long|namespace|new|noexcept|nullptr|private|protected|public|return|short|signed|sizeof|static|struct|switch|template|this|throw|true|try|typedef|typename|union|unsigned|using|virtual|void|volatile|while)\\b"),
            Color.rgb(100, 174, 255)
        ),
        Rule(Pattern.compile("\\b(std|size_t|string|vector|map|unique_ptr|shared_ptr|optional)\\b"), Color.rgb(82, 205, 190)),
        Rule(Pattern.compile("\\b[0-9]+(?:\\.[0-9]+)?[fFuUlL]*\\b"), Color.rgb(205, 170, 115)),
        Rule(Pattern.compile("\\b[A-Za-z_][A-Za-z_0-9]*(?=\\s*\\()"), Color.rgb(220, 196, 130))
    )

    fun apply(editable: Spannable) {
        val length = editable.length
        editable.getSpans(0, length, ForegroundColorSpan::class.java).forEach(editable::removeSpan)
        val source = editable.toString()
        for (rule in rules) {
            val matcher = rule.pattern.matcher(source)
            while (matcher.find()) {
                editable.setSpan(
                    ForegroundColorSpan(rule.color),
                    matcher.start(),
                    matcher.end(),
                    Spannable.SPAN_EXCLUSIVE_EXCLUSIVE
                )
            }
        }
    }
}
