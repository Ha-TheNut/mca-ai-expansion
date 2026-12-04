import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.commons.ClassRemapper;
import org.objectweb.asm.commons.Remapper;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

/**
 * Moves classes from one package prefix to another inside a jar: class names, descriptors, signatures, and string
 * constants that name classes (mixin targets in annotations). Used for MCA's 1.20.1 "universal" jar, whose classes sit
 * under forge/net/conczin/mca and fabric/net/conczin/mca:
 *   strip:  java Relocate.java in.jar out.jar fabric/net/conczin/mca/ net/conczin/mca/ --only fabric/   (compile against it)
 *   add:    java Relocate.java in.jar out.jar net/conczin/mca/ fabric/net/conczin/mca/                   (our built jar)
 * With --only DIR, only entries under DIR are kept, with DIR removed from their path (plus non-class resources at the root).
 */
public class Relocate {
    abstract static class Fixer extends Remapper {
        abstract String fix(String s);
    }

    public static void main(String[] a) throws Exception {
        Path in = Path.of(a[0]), out = Path.of(a[1]);
        String from = a[2], to = a[3];
        String only = a.length > 5 && a[4].equals("--only") ? a[5] : null;
        String fromDot = from.replace('/', '.'), toDot = to.replace('/', '.');
        Fixer r = new Fixer() {
            @Override
            public String map(String internalName) {
                return internalName.startsWith(from) ? to + internalName.substring(from.length()) : internalName;
            }

            @Override
            public Object mapValue(Object value) {
                if (value instanceof String s) {
                    return fix(s);
                }
                return super.mapValue(value);
            }

            public String fix(String s) {
                // "Lnet/conczin/mca/X;..." descriptors, "net/conczin/mca/X" and "net.conczin.mca.X" names, but never twice
                String t = replaceAll(s, from, to);
                return replaceAll(t, fromDot, toDot);
            }

            private String replaceAll(String s, String f, String t) {
                if (!s.contains(f)) {
                    return s;
                }
                StringBuilder b = new StringBuilder();
                int i = 0;
                while (true) {
                    int j = s.indexOf(f, i);
                    if (j < 0) {
                        b.append(s, i, s.length());
                        return b.toString();
                    }
                    // skip if already prefixed (to ends with f)
                    boolean already = t.endsWith(f) && j >= t.length() - f.length() && s.startsWith(t, j - (t.length() - f.length()));
                    b.append(s, i, j).append(already ? f : t);
                    i = j + f.length();
                }
            }
        };
        int n = 0;
        try (ZipFile z = new ZipFile(in.toFile()); ZipOutputStream o = new ZipOutputStream(Files.newOutputStream(out))) {
            for (ZipEntry e : java.util.Collections.list(z.entries())) {
                String name = e.getName();
                if (e.isDirectory() || name.endsWith(".SF") || name.endsWith(".RSA")) {
                    continue;
                }
                if (only != null) {
                    if (name.startsWith(only)) {
                        name = name.substring(only.length());
                    } else if (name.endsWith(".class") || name.startsWith("forge/") || name.startsWith("fabric/")) {
                        continue;
                    } else if (name.equals("fabric.mod.json") && !only.equals("fabric/")
                            || name.equals("META-INF/mods.toml") && !only.equals("forge/")) {
                        continue; // the other loader's mod file: the build tools would read it
                    }
                }
                byte[] data;
                try (InputStream s = z.getInputStream(e)) {
                    data = s.readAllBytes();
                }
                if (name.endsWith(".class")) {
                    ClassReader cr = new ClassReader(data);
                    ClassWriter cw = new ClassWriter(0);
                    ClassVisitor cv = new ClassRemapper(cw, r);
                    cr.accept(cv, 0);
                    data = cw.toByteArray();
                    name = r.map(name.substring(0, name.length() - 6)) + ".class";
                    n++;
                } else if (only == null && name.endsWith(".json") && name.contains("refmap")) {
                    // mixin refmaps name target classes and descriptors as text
                    data = r.fix(new String(data, StandardCharsets.UTF_8)).getBytes(StandardCharsets.UTF_8);
                } else if (only != null && name.equals("META-INF/MANIFEST.MF")) {
                    // a compile-only copy: Loom refuses jars "built with a newer Loom", which does not matter here
                    data = new String(data, StandardCharsets.UTF_8).replaceAll("(?m)^Fabric-Loom-Version:.*\r?\n", "")
                            .getBytes(StandardCharsets.UTF_8);
                }
                o.putNextEntry(new ZipEntry(name));
                o.write(data);
                o.closeEntry();
            }
        }
        System.out.println("relocated " + n + " classes: " + from + " -> " + to);
    }
}
