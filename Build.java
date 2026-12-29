import javax.tools.JavaCompiler;
import javax.tools.ToolProvider;
import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.jar.Attributes;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.jar.Manifest;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * DbDesk build launcher. Needs only a JDK (11 or newer): no Maven, no scripts, no internet.
 *
 * <pre>
 *   java Build.java          compile + self test           -> target\db-desk\db-desk.jar (+ lib\, drivers\)
 *   java Build.java run      build, then start the program
 *   java Build.java exe      build + exe with bundled Java -> dist\DbDesk\DbDesk.exe (JDK 14+)
 *   java Build.java notest   build without the self test
 * </pre>
 *
 * Run it from the folder that holds this file. Kept ASCII-only on purpose: JDK 11-17 read
 * source files in the OS encoding (MS949 on Korean Windows).
 */
public class Build {
    static Path root;

    public static void main(String[] args) throws Exception {
        root = Paths.get("").toAbsolutePath();
        if (!Files.exists(root.resolve("src").resolve("main").resolve("java"))) {
            fail("src\\main\\java not found. Run this from the db-desk folder: " + root);
        }
        String mode = args.length > 0 ? args[0].toLowerCase() : "jar";
        Path javaHome = Paths.get(System.getProperty("java.home"));
        log("JDK = " + javaHome + " (Java " + Runtime.version().feature() + ")");

        Path target = root.resolve("target");
        Path classes = target.resolve("classes");
        Path out = target.resolve("db-desk");
        deleteTree(classes);
        deleteTree(out);

        // 1) compile
        List<Path> libs = jars(root.resolve("lib"));
        compile(root.resolve("src").resolve("main").resolve("java"), classes, libs);
        copyTree(root.resolve("src").resolve("main").resolve("resources"), classes);

        // 2) self test (uses drivers\ and lib-test\ (H2) when present)
        if (!mode.equals("notest") && Files.isDirectory(root.resolve("src").resolve("test").resolve("java"))) {
            selfTest(javaHome, classes, libs);
        }

        // 3) jar + lib + drivers
        Files.createDirectories(out);
        Path jar = out.resolve("db-desk.jar");
        writeJar(classes, jar, libs);
        copyJars(root.resolve("lib"), out.resolve("lib"));
        copyJars(root.resolve("drivers"), out.resolve("drivers"));
        log("OK : " + jar);
        log("Run: javaw -jar " + root.relativize(jar));

        if (mode.equals("run")) {
            new ProcessBuilder(javaExe(javaHome, "java"), "-jar", jar.toString()).directory(out.toFile()).inheritIO().start();
        } else if (mode.equals("exe")) {
            packageExe(javaHome, classes, out);
        }
    }

    static void compile(Path src, Path dest, List<Path> cp) throws IOException {
        List<String> files;
        try (Stream<Path> s = Files.walk(src)) {
            files = s.filter(p -> p.toString().endsWith(".java")).map(Path::toString).collect(Collectors.toList());
        }
        Files.createDirectories(dest);
        JavaCompiler jc = ToolProvider.getSystemJavaCompiler();
        if (jc == null) fail("No Java compiler. This is a JRE; a JDK is required.");
        List<String> opts = new ArrayList<>();
        opts.add("-d");
        opts.add(dest.toString());
        opts.add("-encoding");
        opts.add("UTF-8");
        opts.add("--release");
        opts.add("11");
        opts.add("-Xlint:-options");
        opts.add("-nowarn");
        if (!cp.isEmpty()) {
            opts.add("-cp");
            opts.add(cp.stream().map(Path::toString).collect(Collectors.joining(File.pathSeparator)));
        }
        opts.addAll(files);
        log("javac: " + files.size() + " files -> " + root.relativize(dest));
        int rc = jc.run(null, null, null, opts.toArray(new String[0]));
        if (rc != 0) fail("compile FAILED");
    }

    static void selfTest(Path javaHome, Path classes, List<Path> libs) throws Exception {
        Path testClasses = root.resolve("target").resolve("test-classes");
        deleteTree(testClasses);
        List<Path> cp = new ArrayList<>(libs);
        cp.add(classes);
        compile(root.resolve("src").resolve("test").resolve("java"), testClasses, cp);
        cp.add(0, testClasses);
        String drivers = root.resolve("drivers") + File.pathSeparator + root.resolve("lib-test");
        Path home = root.resolve("target").resolve("test-home");
        deleteTree(home);
        List<String> cmd = new ArrayList<>();
        cmd.add(javaExe(javaHome, "java"));
        cmd.add("-Djava.awt.headless=true");
        cmd.add("-Ddbdesk.drivers=" + drivers);
        cmd.add("-Ddbdesk.home=" + home);
        cmd.add("-Dfile.encoding=UTF-8");
        cmd.add("-cp");
        cmd.add(cp.stream().map(Path::toString).collect(Collectors.joining(File.pathSeparator)));
        cmd.add("com.dbdesk.SelfTest");
        log("self test ...");
        int rc = new ProcessBuilder(cmd).directory(root.toFile()).inheritIO().start().waitFor();
        if (rc != 0) fail("self test FAILED");
    }

    static void writeJar(Path classes, Path jar, List<Path> libs) throws IOException {
        Manifest mf = new Manifest();
        Attributes a = mf.getMainAttributes();
        a.put(Attributes.Name.MANIFEST_VERSION, "1.0");
        a.put(Attributes.Name.MAIN_CLASS, "com.dbdesk.Main");
        a.put(Attributes.Name.CLASS_PATH, libs.stream().map(p -> "lib/" + p.getFileName()).collect(Collectors.joining(" ")));
        a.put(Attributes.Name.IMPLEMENTATION_TITLE, "DbDesk");
        a.put(Attributes.Name.IMPLEMENTATION_VERSION, "1.0.0");
        try (OutputStream os = Files.newOutputStream(jar); JarOutputStream jos = new JarOutputStream(os, mf);
             Stream<Path> s = Files.walk(classes)) {
            for (Path p : (Iterable<Path>) s.sorted()::iterator) {
                if (Files.isDirectory(p) || p.equals(classes)) continue;
                String name = classes.relativize(p).toString().replace('\\', '/');
                jos.putNextEntry(new JarEntry(name));
                Files.copy(p, jos);
                jos.closeEntry();
            }
        }
    }

    static void packageExe(Path javaHome, Path classes, Path appDir) throws Exception {
        String jpackage = javaExe(javaHome, "jpackage");
        if (!new File(jpackage).exists()) fail("jpackage not found. JDK 14 or newer is required for the exe.");
        Path target = root.resolve("target");
        Path runtime = target.resolve("runtime");
        Path dist = root.resolve("dist");
        deleteTree(dist.resolve("DbDesk"));
        deleteTree(runtime);

        // modules for Swing + JDBC drivers (Oracle needs naming/management/xa, PG/MariaDB need sasl/jgss for some logins)
        String[] wanted = {"java.base", "java.desktop", "java.sql", "java.naming", "java.management",
                "java.security.jgss", "java.security.sasl", "java.transaction.xa", "java.xml", "java.logging",
                "java.prefs", "java.datatransfer", "jdk.charsets", "jdk.crypto.ec", "jdk.crypto.cryptoki",
                "jdk.localedata", "jdk.unsupported", "jdk.zipfs", "jdk.net", "jdk.security.auth"};
        String listed = run(javaExe(javaHome, "java"), "--list-modules");
        List<String> mods = new ArrayList<>();
        for (String m : wanted) if (listed.contains(m + "@")) mods.add(m);

        log("jlink: building runtime ...");
        exec(javaExe(javaHome, "jlink"), "--add-modules", String.join(",", mods), "--include-locales=en,ko",
                "--strip-debug", "--no-header-files", "--no-man-pages", "--compress=zip-6", "--output", runtime.toString());
        // the icon is drawn by the program itself, so there is no image file to carry around
        Path icon = target.resolve("DbDesk.ico");
        exec(javaExe(javaHome, "java"), "-Djava.awt.headless=true", "-cp", classes.toString(), "com.dbdesk.ui.AppIcon", icon.toString());
        log("jpackage: creating app image ...");
        exec(jpackage, "--type", "app-image", "--name", "DbDesk", "--app-version", "1.0.0", "--vendor", "DbDesk",
                "--input", appDir.toString(), "--main-jar", "db-desk.jar", "--main-class", "com.dbdesk.Main",
                "--icon", icon.toString(), "--runtime-image", runtime.toString(), "--dest", dist.toString());
        log("OK : " + dist.resolve("DbDesk").resolve("DbDesk.exe"));
        log("Copy the whole dist\\DbDesk folder. JDBC drivers are in DbDesk\\app\\drivers.");
    }

    // ------------------------------------------------------------------ helpers

    static List<Path> jars(Path dir) throws IOException {
        if (!Files.isDirectory(dir)) return new ArrayList<>();
        try (Stream<Path> s = Files.list(dir)) {
            return s.filter(p -> p.toString().toLowerCase().endsWith(".jar")).sorted().collect(Collectors.toList());
        }
    }

    static void copyJars(Path from, Path to) throws IOException {
        Files.createDirectories(to);
        for (Path p : jars(from)) Files.copy(p, to.resolve(p.getFileName()), StandardCopyOption.REPLACE_EXISTING);
    }

    static void copyTree(Path from, Path to) throws IOException {
        if (!Files.isDirectory(from)) return;
        try (Stream<Path> s = Files.walk(from)) {
            for (Path p : (Iterable<Path>) s::iterator) {
                Path d = to.resolve(from.relativize(p).toString());
                if (Files.isDirectory(p)) Files.createDirectories(d);
                else Files.copy(p, d, StandardCopyOption.REPLACE_EXISTING);
            }
        }
    }

    static String javaExe(Path javaHome, String name) {
        boolean win = System.getProperty("os.name").toLowerCase().contains("win");
        return javaHome.resolve("bin").resolve(win ? name + ".exe" : name).toString();
    }

    static String run(String... cmd) throws Exception {
        Process p = new ProcessBuilder(cmd).redirectErrorStream(true).start();
        String s = new String(p.getInputStream().readAllBytes());
        p.waitFor();
        return s;
    }

    static void exec(String... cmd) throws Exception {
        int rc = new ProcessBuilder(cmd).directory(root.toFile()).inheritIO().start().waitFor();
        if (rc != 0) fail(new File(cmd[0]).getName() + " FAILED (exit " + rc + ")");
    }

    static void deleteTree(Path p) throws IOException {
        if (!Files.exists(p)) return;
        try (Stream<Path> s = Files.walk(p)) {
            for (Path x : (Iterable<Path>) s.sorted(Comparator.reverseOrder())::iterator) Files.delete(x);
        }
    }

    static void log(String msg) {
        System.out.println("[build] " + msg);
    }

    static void fail(String msg) {
        System.out.println("[build] ERROR: " + msg);
        System.exit(1);
    }
}
