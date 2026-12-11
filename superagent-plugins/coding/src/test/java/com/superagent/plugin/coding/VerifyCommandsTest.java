package com.superagent.plugin.coding;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class VerifyCommandsTest {

    @TempDir
    Path root;

    private void module(String id, String... deps) throws Exception {
        StringBuilder xml = new StringBuilder("<project><parent><artifactId>p</artifactId></parent><artifactId>" + id
                + "</artifactId><dependencies>");
        for (String d : deps) {
            xml.append("<dependency><groupId>g</groupId><artifactId>").append(d).append("</artifactId></dependency>");
        }
        Files.writeString(Files.createDirectories(root.resolve(id)).resolve("pom.xml"), xml.append("</dependencies></project>"));
    }

    @Test
    void aCommandWhoseModuleAnotherAmChainCoversIsDroppedAndTheRestStayAsWritten() throws Exception {
        module("core");
        module("runtime", "core");
        module("web", "runtime");
        module("docs", "core");

        var m = VerifyCommands.merge(List.of("mvn -pl superagent-x -am test", "mvn -pl runtime -am test", "mvn -pl docs -am test",
                "npm test", "mvn -o -q test", "mvn -pl web -am test"), root);

        assertThat(m.commands()).containsExactly("mvn -pl superagent-x -am test", "mvn -pl docs -am test", "npm test",
                "mvn -o -q test", "mvn -pl web -am test");
        assertThat(m.dropped()).singleElement().asString().contains("mvn -pl runtime -am test", "mvn -pl web -am test");

        // Different goals, or nothing recognisable: nothing changes.
        var same = List.of("mvn -pl runtime -am test", "mvn -pl web -am verify", "npm test");
        assertThat(VerifyCommands.merge(same, root).commands()).isEqualTo(same);
    }

    @Test
    void targetedMavenTestsUseReactorDependenciesWithoutChangingOtherCommands() throws Exception {
        Files.writeString(root.resolve("pom.xml"), "<project/>");
        module("runtime");
        var commands = List.of("mvn -q -pl runtime test -Dtest=A,B", "mvn -pl runtime -am test",
                "mvn -pl missing test -Dtest=A", "mvn -pl runtime test -Dtest=A && echo done");
        assertThat(VerifyCommands.reactorTests(commands, root)).containsExactly(
                "mvn -q -pl runtime -am test -Dtest=A,B -Dsurefire.failIfNoSpecifiedTests=false",
                commands.get(1), commands.get(2), commands.get(3));
    }

    @Test
    void changedModulesGetTheirModuleTestsUnlessAlreadyCovered() throws Exception {
        Files.writeString(root.resolve("pom.xml"), "<project/>");
        module("core");
        module("web", "core");
        module("docs", "core");
        Path nested = Files.createDirectories(root.resolve("plugins/coding"));
        Files.writeString(nested.resolve("pom.xml"), "<project><artifactId>plugin-coding</artifactId></project>");

        // multi-module, nested module, files outside any module (root README) are skipped
        assertThat(VerifyCommands.withModuleTests(List.of("npm test"),
                List.of("web/src/A.java", "web/src/B.java", "docs/x.md", "plugins/coding/src/C.java", "README.md"), root))
                .containsExactly("npm test", "mvn -pl web -am test", "mvn -pl docs -am test", "mvn -pl plugins/coding -am test");

        // single module; a whole-module command or another command's -am chain covers it; a targeted test does not
        assertThat(VerifyCommands.withModuleTests(List.of("mvn -q -pl web -am test"), List.of("web/A.java"), root))
                .containsExactly("mvn -q -pl web -am test");
        assertThat(VerifyCommands.withModuleTests(List.of("mvn -pl web -am test"), List.of("core/A.java"), root))
                .containsExactly("mvn -pl web -am test");
        assertThat(VerifyCommands.withModuleTests(List.of("mvn -pl web -am test -Dtest=A"), List.of("web/A.java"), root))
                .containsExactly("mvn -pl web -am test -Dtest=A", "mvn -pl web -am test");

        // no changed files, or nothing readable: unchanged
        Files.writeString(Files.createDirectories(root.resolve("a;b")).resolve("pom.xml"), "<project/>");
        assertThat(VerifyCommands.withModuleTests(List.of("npm test"), List.of("a;b/X.java"), root)).containsExactly("npm test");
        assertThat(VerifyCommands.withModuleTests(List.of("npm test"), List.of(), root)).containsExactly("npm test");
        assertThat(VerifyCommands.withModuleTests(List.of("npm test"), List.of("web/A.java"), root.resolve("missing")))
                .containsExactly("npm test");
    }

    @Test
    void indentedSubPointsStayWithTheirCriterion() {
        var spec = CodingPrompts.parseSpec("## 验收标准\n1. 单测覆盖：\n   - 甲；\n   - 乙。\n2. 通过\n\n## 验证命令\n```\nmvn test\n```");
        assertThat(spec.criteria()).containsExactly("单测覆盖： 甲； 乙。", "通过");
    }
}
