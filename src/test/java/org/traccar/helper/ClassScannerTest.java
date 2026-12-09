package org.traccar.helper;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.jar.JarOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.traccar.helper.ClassScanner.classNameFromEntry;
import static org.traccar.helper.ClassScanner.classNamesFromJar;

public class ClassScannerTest {

    @TempDir
    private Path tempDirectory;

    @Test
    public void testClassNameFromEntry() {

        assertEquals("FitriderProtocol", classNameFromEntry(
                "org/traccar/protocol", "org/traccar/protocol/FitriderProtocol.class"));

        assertEquals("fitrider.FitriderAckSet", classNameFromEntry(
                "org/traccar/protocol", "org/traccar/protocol/fitrider/FitriderAckSet.class"));

        // Directory entries have no extension and must not be treated as classes
        assertNull(classNameFromEntry("org/traccar/protocol", "org/traccar/protocol/"));
        assertNull(classNameFromEntry("org/traccar/protocol", "org/traccar/protocol/fitrider/"));
        assertNull(classNameFromEntry("org/traccar/protocol", "org/traccar/protocol/.DS_Store"));
        assertNull(classNameFromEntry("org/traccar/protocol", "org/traccar/protocol/README"));

    }

    @Test
    public void testClassNamesFromJar() throws IOException {

        byte[] classFile = {(byte) 0xCA, (byte) 0xFE, (byte) 0xBA, (byte) 0xBE};
        Path jarPath = tempDirectory.resolve("classes.jar");
        try (var stream = new JarOutputStream(Files.newOutputStream(jarPath))) {
            for (String name : new String[] {
                    "org/traccar/protocol/",
                    "org/traccar/protocol/fitrider/",
                    "org/traccar/protocol/FitriderProtocol.class",
                    "org/traccar/protocol/fitrider/FitriderAckSet.class"}) {
                stream.putNextEntry(new JarEntry(name));
                if (name.endsWith(".class")) {
                    stream.write(classFile);
                }
                stream.closeEntry();
            }
        }

        try (var jarFile = new JarFile(jarPath.toFile())) {
            var names = classNamesFromJar(jarFile, "org/traccar/protocol");
            assertTrue(names.contains("FitriderProtocol"), names.toString());
            assertTrue(names.contains("fitrider.FitriderAckSet"), names.toString());
        }

    }

}
