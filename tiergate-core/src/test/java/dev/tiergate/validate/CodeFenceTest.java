package dev.tiergate.validate;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class CodeFenceTest {

    @Test
    void unwrapsFenceWithLanguageTag() {
        assertEquals("{\"a\":1}", CodeFence.unwrap("```json\n{\"a\":1}\n```"));
    }

    @Test
    void unwrapsBareFenceAndSurroundingWhitespace() {
        assertEquals("x = 1;", CodeFence.unwrap("\n  ```\nx = 1;\n```  \n"));
    }

    @Test
    void keepsInnerContentExactly() {
        assertEquals("line1\n\nline3", CodeFence.unwrap("```text\nline1\n\nline3\n```"));
    }

    @Test
    void handlesWindowsLineEndings() {
        assertEquals("{}", CodeFence.unwrap("```json\r\n{}\r\n```"));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "no fence at all",
            "Here it is:\n```json\n{}\n```",          // prose before
            "```json\n{}\n```\nHope that helps!",     // prose after
            "```json\n{}",                            // unclosed
            "```json {} ```"                          // not on its own line
    })
    void leavesAnythingElseUnchanged(String output) {
        assertEquals(output, CodeFence.unwrap(output));
    }
}
