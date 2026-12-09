package com.kix.cpp

import android.graphics.Color
import android.text.Spannable
import android.text.style.ForegroundColorSpan
import java.util.regex.Pattern

class SyntaxHighlighter {
    private data class Rule(val pattern: Pattern, val color: Int)

    fun apply(editable: Spannable, theme: String = "Vim") {
        val vim = theme == "Vim"
        val colors = if (vim) {
            listOf(
                Color.rgb(135, 215, 255), // functions
                Color.rgb(255, 95, 95),   // keywords
                Color.rgb(135, 215, 175), // types
                Color.rgb(135, 175, 215), // standard library
                Color.rgb(255, 215, 95),  // numbers
                Color.rgb(215, 175, 95),  // constants
                Color.rgb(95, 135, 95),   // comments
                Color.rgb(175, 215, 135), // strings
                Color.rgb(215, 135, 255)  // preprocessor
            )
        } else {
            listOf(
                Color.rgb(220, 196, 130),
                Color.rgb(100, 174, 255),
                Color.rgb(82, 205, 190),
                Color.rgb(82, 205, 190),
                Color.rgb(205, 170, 115),
                Color.rgb(205, 170, 115),
                Color.rgb(118, 150, 132),
                Color.rgb(225, 173, 119),
                Color.rgb(198, 145, 255)
            )
        }

        val rules = listOf(
            Rule(Pattern.compile("\\b[A-Za-z_][A-Za-z_0-9]*(?=\\s*\\()"), colors[0]),
            Rule(
                Pattern.compile("\\b(alignas|alignof|asm|auto|bool|break|case|catch|char|class|const|constexpr|continue|default|delete|do|double|else|enum|explicit|extern|false|float|for|friend|if|inline|int|long|namespace|new|noexcept|nullptr|private|protected|public|register|return|short|signed|sizeof|static|struct|switch|template|this|throw|true|try|typedef|typename|union|unsigned|using|virtual|void|volatile|while)\\b"),
                colors[1]
            ),
            Rule(
                Pattern.compile("\\b(size_t|ptrdiff_t|string|string_view|vector|array|map|set|pair|tuple|unique_ptr|shared_ptr|weak_ptr|optional|variant|span|istream|ostream|ifstream|ofstream|stringstream|uint8_t|uint16_t|uint32_t|uint64_t|int8_t|int16_t|int32_t|int64_t|Vector2|Vector3|Vector4|Quaternion|Matrix|Color|Rectangle|Camera2D|Camera3D|Camera|Texture2D|TextureCubemap|Image|Font|Mesh|Model|Material|Shader|RenderTexture2D|Sound|Music|Wave)\\b"),
                colors[2]
            ),
            Rule(Pattern.compile("\\b(std|cout|cin|cerr|clog|endl|printf|scanf|malloc|calloc|realloc|free|strlen|memcpy|memset)\\b"), colors[3]),
            Rule(Pattern.compile("\\b[0-9]+(?:\\.[0-9]+)?(?:[eE][+-]?[0-9]+)?[fFuUlL]*\\b"), colors[4]),
            Rule(Pattern.compile("\\b(NULL|EOF|__LINE__|__FILE__)\\b"), colors[5]),
            Rule(Pattern.compile("\\b[A-Z][A-Z0-9_]{2,}\\b"), colors[5]),
            Rule(Pattern.compile("//[^\\n]*|/\\*[\\s\\S]*?\\*/"), colors[6]),
            Rule(Pattern.compile("\"(?:\\\\.|[^\"\\\\])*\"|'(?:\\\\.|[^'\\\\])*'"), colors[7]),
            Rule(Pattern.compile("#\\s*[a-zA-Z_][a-zA-Z_0-9]*[^\\n]*"), colors[8])
        )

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
