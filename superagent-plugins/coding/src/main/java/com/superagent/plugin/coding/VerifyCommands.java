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
import java.util.List;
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
     * Makes sure each Maven module the change touches gets its module-level tests run: appends
     * {@code mvn -pl <module dir> -am test} for every module (nearest ancestor with a pom.xml of a changed file) that no
     * command already covers (same module run whole, or inside another command's {@code -am} chain). A targeted
     * {@code -Dtest=...} command does not count: it is narrower than the module's tests. Nothing readable: unchanged.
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
                }
                if (!covered && SAFE_DIR.matcher(dir).matches()) { // the dir goes into a shell string: odd names are skipped
                    out.add("mvn -pl " + dir + " -am test");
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

    private static final Pattern SAFE_DIR = Pattern.compile("[\\w.][\\w./-]*");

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
