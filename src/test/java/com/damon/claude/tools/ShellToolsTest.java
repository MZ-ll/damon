package com.damon.claude.tools;

import java.nio.file.Path;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

@EnabledOnOs(OS.WINDOWS)
class ShellToolsTest {

    private final ShellTools tools = ShellTools.builder().build();

    @Test
    void readsChineseFromStdoutAndStderr() {
        String output = tools.bash("echo 中文输出 & echo 中文错误 1>&2", 5000L, null, false);

        assertChineseOutput(output);
    }

    @Test
    void readsUtf8ShellOutputIndependentlyOfJvmNativeEncoding() {
        String output = tools.bash("chcp 65001 >nul && echo 中文输出 & echo 中文错误 1>&2",
                5000L, null, false);

        assertChineseOutput(output);
    }

    @Test
    void readsUtf8OutputFromExternalPrograms() throws Exception {
        Path java = Path.of(System.getProperty("java.home"), "bin", "java.exe");
        Path classes = Path.of(ShellToolsTest.class.getProtectionDomain()
                .getCodeSource().getLocation().toURI());
        String command = "\"" + java + "\" -Dfile.encoding=UTF-8 -cp \"" + classes
                + "\" \"" + Utf8Output.class.getName() + "\"";

        assertChineseOutput(tools.bash(command, 10000L, null, false));
    }

    @Test
    void readsChineseCommandErrors() {
        String output = tools.bash("不存在的命令_damon_encoding_test", 5000L, null, false);

        assertTrue(output.contains("不存在的命令_damon_encoding_test"), output);
        assertTrue(output.contains("STDERR:"), output);
        assertTrue(output.contains("Exit code:"), output);
        assertFalse(output.contains("\uFFFD"), output);
    }

    @Test
    void readsChineseFromBackgroundStdoutAndStderr() throws InterruptedException {
        String started = tools.bash("chcp 65001 >nul && echo 中文输出 & echo 中文错误 1>&2",
                5000L, null, true);
        assertTrue(started.startsWith("bash_id: "), started);
        String shellId = started.substring("bash_id: ".length(), started.indexOf('\n'));
        StringBuilder output = new StringBuilder();
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        try {
            do {
                output.append(tools.bashOutput(shellId, null));
                if (output.indexOf("中文输出") >= 0 && output.indexOf("中文错误") >= 0
                        && output.indexOf("Status: Completed") >= 0) {
                    break;
                }
                Thread.sleep(20);
            }
            while (System.nanoTime() < deadline);

            assertChineseOutput(output.toString());
            assertTrue(output.indexOf("Status: Completed") >= 0, output.toString());
        }
        finally {
            tools.killShell(shellId);
        }
    }

    private static void assertChineseOutput(String output) {
        assertTrue(output.contains("中文输出"), output);
        assertTrue(output.contains("中文错误"), output);
        assertFalse(output.contains("\uFFFD"), output);
    }

    public static class Utf8Output {

        public static void main(String[] args) throws java.io.IOException {
            System.out.write("中文输出\n".getBytes(java.nio.charset.StandardCharsets.UTF_8));
            System.err.write("中文错误\n".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        }
    }
}
