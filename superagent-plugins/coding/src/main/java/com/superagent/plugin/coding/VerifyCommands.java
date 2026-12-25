package com.superagent.plugin.coding;

import com.superagent.core.workspace.WorkspaceFiles;
import com.superagent.core.workspace.WorkspaceRef;
import com.superagent.runtime.workspace.Workspaces;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;

/**
 * Drops a {@code mvn -pl X -am <goal>} that another command's {@code -am} chain already runs (web's chain holds
 * runtime, so testing both runs runtime's tests twice). Anything not in that exact shape is left as written.
 */
final class VerifyCommands {

    private VerifyCommands() {
    }

    private static final Pattern MVN = Pattern.compile(
            "^mvn((?:\\s+-[oq])*)\\s+-pl\\s+([\\w.-]+)\\s+-am((?:\\s+-[oq])*)\\s+(test|verify|install)$");

    record Merged(List<String> commands, List<String> dropped) {
    }

    /** Run targeted Maven tests with the checked-out reactor dependencies, not potentially stale installed jars. */
    static List<String> reactorTests(List<String> commands, Path root) {
        WorkspaceRef ws = WorkspaceRef.of(root.toString());
        WorkspaceFiles files = Workspaces.files();
        List<String> out = new ArrayList<>();
        Pattern targeted = Pattern.compile("^mvn(?:\\s+-[oq])*\\s+-pl\\s+([\\w.-]+)\\s+test\\s+-Dtest=([\\w.$,*-]+)$");
        for (String command : commands) {
            Matcher match = targeted.matcher(command.strip());
            if (match.matches()) {
                try {
                    if (files.stat(ws, "pom.xml").isPresent() && files.stat(ws, match.group(1) + "/pom.xml").isPresent()) {
                        out.add(command.strip().replaceFirst("\\s+test\\s+", " -am test ")
                                + " -Dsurefire.failIfNoSpecifiedTests=false");
                        continue;
                    }
                } catch (IOException | IllegalArgumentException ignored) {
                    // An unreadable workspace stays as specified by the task.
                }
            }
            out.add(command);
        }
        return out;
    }

    /**
     * Makes sure each Maven module whose code the change touches gets its own module tests run: appends
     * {@code mvn -q -pl <module dir> -am test -Dtest=<its test classes> -Dsurefire.failIfNoSpecifiedTests=false} for
     * every module (nearest ancestor with a pom.xml of a changed code file) that no command already covers (same
     * module run whole, or inside another command's {@code -am} chain). The {@code -Dtest} list keeps the upstream
     * modules' tests from running: only this module's own tests do. Docs and configuration files don't add module
     * tests. Nothing readable: unchanged.
     */
    static List<String> withModuleTests(List<String> commands, List<String> changedFiles, Path root) {
        if (changedFiles == null || changedFiles.isEmpty()) {
            return commands;
        }
        try {
            WorkspaceRef ws = WorkspaceRef.of(root.toString());
            WorkspaceFiles files = Workspaces.files();
            Map<String, String> modules = new LinkedHashMap<>(); // dir -> artifactId
            Map<String, Boolean> isModule = new HashMap<>();
            for (String file : changedFiles) {
                if (!code(file)) {
                    continue;
                }
                String dir = file;
                int slash;
                while ((slash = dir.lastIndexOf('/')) > 0) {
                    dir = dir.substring(0, slash);
                    if (isModule.computeIfAbsent(dir, d -> pom(files, ws, d))) {
                        modules.computeIfAbsent(dir, d -> artifactId(files, ws, d));
                        break;
                    }
                }
            }
            if (modules.isEmpty()) {
                return commands;
            }
            Map<String, Set<String>> chains = chains(root);
            List<String> out = new ArrayList<>(commands);
            for (Map.Entry<String, String> m : modules.entrySet()) {
                String dir = m.getKey();
                String id = m.getValue();
                boolean covered = false;
                for (String c : out) {
                    Matcher mvn = MODULE_TEST.matcher(c.strip());
                    if (mvn.matches()) {
                        String pl = mvn.group(2);
                        covered = pl.equals(dir) || pl.equals(id)
                                || (id != null && chains.getOrDefault(pl, Set.of()).contains(id));
                        if (covered) {
                            break;
                        }
                    }
                    Matcher scoped = SCOPED_MODULE_TEST.matcher(c.strip());
                    if (scoped.matches() && (scoped.group(1).equals(dir) || scoped.group(1).equals(id))) {
                        covered = true;
                        break;
                    }
                }
                if (!covered && safeDir(dir)) { // the dir goes into a shell string: odd names are skipped
                    out.add(moduleTest(files, ws, dir));
                }
            }
            return out;
        } catch (IOException | IllegalArgumentException | javax.xml.parsers.ParserConfigurationException
                 | org.xml.sax.SAXException e) {
            return commands; // can't read the workspace: change nothing
        }
    }

    /** {@code mvn [-o|-q] -pl <module or dir> [-am] test|verify|install}, with no further arguments. */
    private static final Pattern MODULE_TEST = Pattern.compile(
            "^mvn((?:\\s+-[oq])*)\\s+-pl\\s+([\\w./-]+)(?:\\s+-am)((?:\\s+-[oq])*)\\s+(test|verify|install)$");

    /** A module-test command the platform added: only that module's own tests run. */
    private static final Pattern SCOPED_MODULE_TEST = Pattern.compile(
            "^mvn(?:\\s+-[oq])*\\s+-pl\\s+([\\w./-]+)\\s+-am\\s+(?:test\\s+-Dtest=\\S+\\s+-Dsurefire\\.failIfNoSpecifiedTests=false|test-compile)$");

    private static final Pattern SAFE_DIR = Pattern.compile("[\\w.][\\w./-]*");

    /** A plain Java class name: letters, digits, underscores, dollar signs and dots only. */
    private static final Pattern SAFE_TEST_CLASS = Pattern.compile("[A-Za-z_$][\\w$]*(\\.[A-Za-z_$][\\w$]*)*");

    /** Docs, configuration and assets: a change to them alone doesn't call for a module's tests. */
    private static final Set<String> DOC_OR_CONFIG = Set.of("md", "markdown", "txt", "rst", "adoc",
            "yml", "yaml", "properties", "json", "toml", "ini", "cfg", "conf", "lock",
            "png", "jpg", "jpeg", "gif", "svg", "ico", "pdf");

    private static boolean code(String path) {
        if (path.startsWith("docs/")) {
            return false;
        }
        int dot = path.lastIndexOf('.');
        int slash = path.lastIndexOf('/');
        if (dot < slash) {
            return true;
        }
        return !DOC_OR_CONFIG.contains(path.substring(dot + 1).toLowerCase(Locale.ROOT));
    }

    /** The module's own tests, run through the reactor without running the modules it depends on. */
    private static String moduleTest(WorkspaceFiles files, WorkspaceRef ws, String dir) {
        List<String> tests = testClasses(files, ws, dir);
        if (tests.isEmpty()) {
            return "mvn -q -pl " + dir + " -am test-compile";
        }
        return "mvn -q -pl " + dir + " -am test -Dtest=" + String.join(",", tests)
                + " -Dsurefire.failIfNoSpecifiedTests=false";
    }

    private static List<String> testClasses(WorkspaceFiles files, WorkspaceRef ws, String dir) {
        List<String> out = new ArrayList<>();
        collectTests(files, ws, dir + "/src/test/java", "", 0, out);
        out.sort(String::compareTo);
        return out;
    }

    /** A module directory that is plain path characters with no {@code ..} segment (it goes into a shell string). */
    private static boolean safeDir(String dir) {
        if (!SAFE_DIR.matcher(dir).matches()) {
            return false;
        }
        for (String part : dir.split("/")) {
            if (part.isEmpty() || part.equals("..") || part.startsWith("-")) {
                return false;
            }
        }
        return true;
    }

    private static void collectTests(WorkspaceFiles files, WorkspaceRef ws, String base, String rel, int depth,
                                     List<String> out) {
        if (depth > 20) {
            return;
        }
        List<String> names;
        try {
            names = files.list(ws, rel.isEmpty() ? base : base + "/" + rel);
        } catch (IOException | IllegalArgumentException e) {
            return;
        }
        for (String name : names) {
            String path = rel.isEmpty() ? name : rel + "/" + name;
            WorkspaceFiles.Entry entry;
            try {
                var found = files.stat(ws, base + "/" + path);
                if (found.isEmpty()) {
                    continue;
                }
                entry = found.get();
            } catch (IOException | IllegalArgumentException e) {
                continue;
            }
            if (entry.directory()) {
                collectTests(files, ws, base, path, depth + 1, out);
            } else if (testClass(name)) {
                String cls = path.substring(0, path.length() - ".java".length()).replace('/', '.');
                // The name goes into a shell command string: only a plain Java class name may (injection guard).
                if (SAFE_TEST_CLASS.matcher(cls).matches()) {
                    out.add(cls);
                }
            }
        }
    }

    /** The default surefire includes: Test*, *Test, *Tests, *TestCase. */
    private static boolean testClass(String name) {
        return name.endsWith(".java") && (name.startsWith("Test") || name.endsWith("Test.java")
                || name.endsWith("Tests.java") || name.endsWith("TestCase.java"));
    }

    /** {@code on project <artifact>: There are test failures} from surefire. */
    private static final Pattern FAILED_MODULE = Pattern.compile("on project ([\\w.-]+): There are test failures");

    /**
     * The Maven modules whose tests failed in these check logs and that this change can't affect: modules that
     * neither changed nor depend on a module that did. Empty when any failure is in a module the change touches,
     * when a changed file can't be placed in a module (the parent pom, say), or when the logs don't say which module
     * failed.
     */
    static List<String> unrelatedModules(List<String> logs, List<String> changedFiles, Path root) {
        if (logs == null || logs.isEmpty() || changedFiles == null || changedFiles.isEmpty()) {
            return List.of();
        }
        Set<String> failed = new LinkedHashSet<>();
        for (String log : logs) {
            if (log == null) {
                continue;
            }
            Matcher m = FAILED_MODULE.matcher(log);
            while (m.find()) {
                failed.add(m.group(1));
            }
        }
        if (failed.isEmpty()) {
            return List.of();
        }
        try {
            WorkspaceRef ws = WorkspaceRef.of(root.toString());
            WorkspaceFiles files = Workspaces.files();
            Map<String, Boolean> isModule = new HashMap<>();
            Set<String> changed = new LinkedHashSet<>();
            for (String file : changedFiles) {
                boolean found = false;
                String dir = file;
                int slash;
                while ((slash = dir.lastIndexOf('/')) > 0) {
                    dir = dir.substring(0, slash);
                    if (isModule.computeIfAbsent(dir, d -> pom(files, ws, d))) {
                        String id = artifactId(files, ws, dir);
                        if (id == null) {
                            return List.of();
                        }
                        changed.add(id);
                        found = true;
                        break;
                    }
                }
                if (!found && code(file)) {
                    return List.of(); // a changed build file outside any module (the parent pom): can't tell
                }
            }
            if (changed.isEmpty()) {
                return List.of();
            }
            Map<String, Set<String>> chains = chains(root);
            List<String> unrelated = new ArrayList<>();
            for (String module : failed) {
                Set<String> deps = chains.get(module);
                if (deps == null) {
                    return List.of();
                }
                if (changed.stream().anyMatch(deps::contains)) {
                    return List.of(); // the failing module is one the change touched or depends on
                }
                if (!unrelated.contains(module)) {
                    unrelated.add(module);
                }
            }
            return unrelated;
        } catch (IOException | IllegalArgumentException | javax.xml.parsers.ParserConfigurationException
                 | org.xml.sax.SAXException e) {
            return List.of(); // can't read the workspace: fix as before
        }
    }

    private static boolean pom(WorkspaceFiles files, WorkspaceRef ws, String dir) {
        try {
            return files.stat(ws, dir + "/pom.xml").map(e -> !e.directory()).orElse(false);
        } catch (IOException | IllegalArgumentException e) {
            return false;
        }
    }

    private static String artifactId(WorkspaceFiles files, WorkspaceRef ws, String dir) {
        try (java.io.InputStream in = files.open(ws, dir + "/pom.xml")) {
            return child(builder().parse(in).getDocumentElement(), "artifactId");
        } catch (IOException | IllegalArgumentException | javax.xml.parsers.ParserConfigurationException
                 | org.xml.sax.SAXException e) {
            return null;
        }
    }

    /** {@code root}: the repository whose module poms give the dependencies. */
    static Merged merge(List<String> commands, Path root) {
        commands = reactorTests(commands, root);
        Map<String, Set<String>> chains = null;
        Map<Integer, String[]> parsed = new LinkedHashMap<>(); // index -> {module, flags, goal}
        for (int i = 0; i < commands.size(); i++) {
            Matcher m = MVN.matcher(commands.get(i).strip());
            if (m.matches()) {
                parsed.put(i, new String[]{m.group(2), (m.group(1) + m.group(3)).replaceAll("\\s+", " ").strip(), m.group(4)});
            }
        }
        if (parsed.size() < 2) {
            return new Merged(commands, List.of());
        }
        try {
            chains = chains(root);
        } catch (IOException | javax.xml.parsers.ParserConfigurationException | org.xml.sax.SAXException e) {
            return new Merged(commands, List.of()); // can't read the poms: change nothing
        }
        List<String> kept = new ArrayList<>();
        List<String> dropped = new ArrayList<>();
        for (int i = 0; i < commands.size(); i++) {
            String[] a = parsed.get(i);
            String by = null;
            if (a != null && chains.containsKey(a[0])) {
                for (Map.Entry<Integer, String[]> e : parsed.entrySet()) {
                    String[] b = e.getValue();
                    boolean same = e.getKey() != i && b[2].equals(a[2]) && b[1].equals(a[1]) && chains.containsKey(b[0])
                            && chains.get(b[0]).contains(a[0]);
                    // two commands covering each other (same module twice): keep the first
                    boolean twin = same && b[0].equals(a[0]) && e.getKey() > i;
                    if (same && !twin) {
                        by = commands.get(e.getKey());
                        break;
                    }
                }
            }
            if (by == null) {
                kept.add(commands.get(i));
            } else {
                dropped.add("`" + commands.get(i) + "`（已被 `" + by + "` 的 -am 依赖链覆盖）");
            }
        }
        return new Merged(kept, dropped);
    }

    /** Each module with every module it needs, itself included. */
    private static Map<String, Set<String>> chains(Path root)
            throws IOException, javax.xml.parsers.ParserConfigurationException, org.xml.sax.SAXException {
        Map<String, Set<String>> direct = new HashMap<>();
        WorkspaceRef ws = WorkspaceRef.of(root.toString());
        WorkspaceFiles files = Workspaces.files();
        for (String d : files.list(ws, "")) {
            String pom = d + "/pom.xml";
            boolean module;
            try {
                module = files.stat(ws, pom).map(e -> !e.directory()).orElse(false);
            } catch (IllegalArgumentException e) {
                module = false; // a link: not followed
            }
            if (module) {
                try (java.io.InputStream in = files.open(ws, pom)) {
                    Document doc = builder().parse(in);
                    Element project = doc.getDocumentElement();
                    String id = child(project, "artifactId");
                    Set<String> deps = new HashSet<>();
                    NodeList lists = project.getChildNodes();
                    for (int i = 0; i < lists.getLength(); i++) {
                        if (lists.item(i) instanceof Element e && e.getTagName().equals("dependencies")) {
                            NodeList ds = e.getElementsByTagName("dependency");
                            for (int j = 0; j < ds.getLength(); j++) {
                                String dep = child((Element) ds.item(j), "artifactId");
                                if (dep != null) {
                                    deps.add(dep);
                                }
                            }
                        }
                    }
                    if (id != null) {
                        direct.put(id, deps);
                    }
                }
            }
        }
        Map<String, Set<String>> out = new HashMap<>();
        for (String m : direct.keySet()) {
            Set<String> seen = new HashSet<>(Set.of(m));
            List<String> todo = new ArrayList<>(List.of(m));
            while (!todo.isEmpty()) {
                for (String dep : direct.getOrDefault(todo.remove(todo.size() - 1), Set.of())) {
                    if (direct.containsKey(dep) && seen.add(dep)) {
                        todo.add(dep);
                    }
                }
            }
            out.put(m, seen);
        }
        return out;
    }

    /** The poms come from the repository being worked on, so no DOCTYPE and no external entities. */
    private static DocumentBuilder builder() throws javax.xml.parsers.ParserConfigurationException {
        DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
        f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        f.setFeature("http://xml.org/sax/features/external-general-entities", false);
        f.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
        f.setXIncludeAware(false);
        f.setExpandEntityReferences(false);
        f.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
        f.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
        return f.newDocumentBuilder();
    }

    private static String child(Element e, String tag) {
        for (Node n = e.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n instanceof Element c && c.getTagName().equals(tag)) {
                return c.getTextContent().strip();
            }
        }
        return null;
    }
}
