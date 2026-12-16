package io.kestra.plugin.helm.shared;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.everyItem;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.startsWith;

class LibraryJarTest {
    private static final Path MAIN_CLASSES = Path.of("build", "classes", "java", "main");
    private static final Path MAIN_RESOURCES = Path.of("build", "resources", "main");

    @Test
    void onlySharedClasses() throws IOException {
        try (var files = Files.walk(MAIN_CLASSES)) {
            var classes = files.filter(Files::isRegularFile)
                .map(file -> MAIN_CLASSES.relativize(file).toString())
                .toList();

            assertThat(classes, is(not(empty())));
            assertThat(classes, everyItem(startsWith("io/kestra/plugin/helm/shared/")));
        }
    }

    @Test
    void registersNoPlugin() throws IOException {
        try (var classes = Files.walk(MAIN_CLASSES); var resources = Files.exists(MAIN_RESOURCES) ? Files.walk(MAIN_RESOURCES) : Stream.<Path>empty()) {
            var registrations = Stream.concat(classes, resources).filter(file -> file.toString().contains("META-INF")).toList();

            assertThat(registrations, is(empty()));
        }
    }
}
