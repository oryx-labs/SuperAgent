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
    void changedModulesGetTheirOwnModuleTestsUnlessAlreadyCovered() throws Exception {
        Files.writeString(root.resolve("pom.xml"), "<project/>");
        module("core");
        module("web", "core");
        module("docs", "core");
        module("plain", "core");
        Path nested = Files.createDirectories(root.resolve("plugins/coding"));
        Files.writeString(nested.resolve("pom.xml"), "<project><artifactId>plugin-coding</artifactId></project>");
        Files.createDirectories(root.resolve("web/src/test/java/com/superagent/web/sub"));
        Files.writeString(root.resolve("web/src/test/java/com/superagent/web/WebTest.java"), "class WebTest {}");
        Files.writeString(root.resolve("web/src/test/java/com/superagent/web/sub/MoreTests.java"), "class MoreTests {}");
        Files.createDirectories(root.resolve("plugins/coding/src/test/java/com/superagent/plugin/coding"));
        Files.writeString(root.resolve("plugins/coding/src/test/java/com/superagent/plugin/coding/CodingTest.java"),
                "class CodingTest {}");
        String webTests = "com.superagent.web.WebTest,com.superagent.web.sub.MoreTests";
        String webCmd = "mvn -q -pl web -am test -Dtest=" + webTests + " -Dsurefire.failIfNoSpecifiedTests=false";
        String codingCmd = "mvn -q -pl plugins/coding -am test -Dtest=com.superagent.plugin.coding.CodingTest"
                + " -Dsurefire.failIfNoSpecifiedTests=false";

        // multi-module, nested module; docs and configuration add no tests; a module with no tests is only compiled
        assertThat(VerifyCommands.withModuleTests(List.of("npm test"),
                List.of("web/src/A.java", "web/src/B.java", "docs/x.md", "web/src/main/resources/application.yml",
                        "plugins/coding/src/C.java", "plain/src/P.java", "README.md"), root))
                .containsExactly("npm test", webCmd, codingCmd, "mvn -q -pl plain -am test-compile");

        // single module; a whole-module command or another command's -am chain covers it; a targeted test does not;
        // a module command the platform already added is not added twice
        assertThat(VerifyCommands.withModuleTests(List.of("mvn -q -pl web -am test"), List.of("web/A.java"), root))
                .containsExactly("mvn -q -pl web -am test");
        assertThat(VerifyCommands.withModuleTests(List.of("mvn -pl web -am test"), List.of("core/A.java"), root))
                .containsExactly("mvn -pl web -am test");
        assertThat(VerifyCommands.withModuleTests(List.of("mvn -pl web -am test -Dtest=A"), List.of("web/A.java"), root))
                .containsExactly("mvn -pl web -am test -Dtest=A", webCmd);
        assertThat(VerifyCommands.withModuleTests(List.of(webCmd), List.of("web/A.java"), root))
                .containsExactly(webCmd);

        // no changed files, only docs/config, or nothing readable: unchanged
        Files.writeString(Files.createDirectories(root.resolve("a;b")).resolve("pom.xml"), "<project/>");
        assertThat(VerifyCommands.withModuleTests(List.of("npm test"), List.of("a;b/X.java"), root)).containsExactly("npm test");
        assertThat(VerifyCommands.withModuleTests(List.of("npm test"), List.of(), root)).containsExactly("npm test");
        assertThat(VerifyCommands.withModuleTests(List.of("npm test"),
                List.of("web/src/main/resources/application.yml"), root)).containsExactly("npm test");
        assertThat(VerifyCommands.withModuleTests(List.of("npm test"), List.of("web/A.java"), root.resolve("missing")))
                .containsExactly("npm test");
    }

    @Test
    void aFailureInAModuleTheChangeCantAffectIsSeparatedFromOnesItCan() throws Exception {
        Files.writeString(root.resolve("pom.xml"), "<project/>");
        module("core");
        module("runtime", "core");
        module("orchestrator", "runtime");
        String failed = "[ERROR] Failed to execute goal maven-surefire-plugin:3.5.3:test (default-test) "
                + "on project runtime: There are test failures.";

        // runtime doesn't depend on orchestrator: a failure there is not this change's
        assertThat(VerifyCommands.unrelatedModules(List.of("ok", failed), List.of("orchestrator/src/A.java"), root))
                .containsExactly("runtime");
        // runtime itself changed, or a module runtime depends on: the failure may be this change's
        assertThat(VerifyCommands.unrelatedModules(List.of(failed), List.of("runtime/src/A.java"), root)).isEmpty();
        assertThat(VerifyCommands.unrelatedModules(List.of(failed), List.of("core/src/A.java"), root)).isEmpty();
        // a config file in the failing module still lands in that module
        assertThat(VerifyCommands.unrelatedModules(List.of(failed),
                List.of("runtime/src/main/resources/application.yml"), root)).isEmpty();
        // an unmapped build file (the parent pom), or a log that doesn't name the module: keep fixing
        assertThat(VerifyCommands.unrelatedModules(List.of(failed), List.of("pom.xml"), root)).isEmpty();
        assertThat(VerifyCommands.unrelatedModules(List.of("plain failure"), List.of("orchestrator/src/A.java"), root))
                .isEmpty();
        assertThat(VerifyCommands.unrelatedModules(List.of(failed), List.of("docs/a.md"), root)).isEmpty();
    }

    @Test
    void testClassNamesThatAreNotPlainJavaNamesAreLeftOutOfTheCommand() throws Exception {
        Files.writeString(root.resolve("pom.xml"), "<project/>");
        module("web");
        Path tests = Files.createDirectories(root.resolve("web/src/test/java/demo"));
        Files.writeString(tests.resolve("GoodTest.java"), "class GoodTest {}");
        Files.writeString(tests.resolve("Evil;touch PWNEDTest.java"), "class Evil {}");

        assertThat(VerifyCommands.withModuleTests(List.of("npm test"), List.of("web/src/A.java"), root))
                .containsExactly("npm test",
                        "mvn -q -pl web -am test -Dtest=demo.GoodTest -Dsurefire.failIfNoSpecifiedTests=false");
    }

    @Test
    void indentedSubPointsStayWithTheirCriterion() {
        var spec = CodingPrompts.parseSpec("## 验收标准\n1. 单测覆盖：\n   - 甲；\n   - 乙。\n2. 通过\n\n## 验证命令\n```\nmvn test\n```");
        assertThat(spec.criteria()).containsExactly("单测覆盖： 甲； 乙。", "通过");
    }
}
