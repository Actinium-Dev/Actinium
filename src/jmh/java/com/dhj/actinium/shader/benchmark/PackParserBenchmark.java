package com.dhj.actinium.shader.benchmark;

import com.google.common.collect.ImmutableList;
import net.coderbot.iris.shaderpack.CommentDirective;
import net.coderbot.iris.shaderpack.CommentDirectiveParser;
import net.coderbot.iris.shaderpack.ConstDirectiveParser;
import net.coderbot.iris.shaderpack.include.AbsolutePackPath;
import net.coderbot.iris.shaderpack.include.FileNode;
import net.coderbot.iris.shaderpack.option.OptionAnnotatedSource;
import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Param;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.Setup;
import org.openjdk.jmh.annotations.State;
import org.openjdk.jmh.infra.Blackhole;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/** One operation parses every shader file in the selected ZIPs, with decompression outside the timed region. */
@State(Scope.Benchmark)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.MILLISECONDS)
public class PackParserBenchmark {
    private record Source(String path, String text, ImmutableList<String> lines) {}

    @Param("run/client/shaderpacks")
    public String directory;
    private final List<Source> sources = new ArrayList<>();

    @Setup
    public void load() throws IOException {
        Pattern shader = Pattern.compile("(?i).*/shaders/(.+\\.(?:[fvctg]sh|tcs|tes|glsl|inc))$");
        try (var paths = Files.list(Path.of(directory))) {
            for (Path path : paths.filter(p -> p.toString().endsWith(".zip")).sorted().toList()) {
                try (var zip = new ZipFile(path.toFile())) {
                    for (var entry : zip.stream().sorted(Comparator.comparing(ZipEntry::getName)).toList()) {
                        var match = shader.matcher("/" + entry.getName());
                        if (!match.matches()) continue;
                        try (var input = zip.getInputStream(entry)) {
                            String text = new String(input.readAllBytes(), StandardCharsets.UTF_8);
                            sources.add(new Source("/" + match.group(1), text, ImmutableList.copyOf(text.lines().iterator())));
                        }
                    }
                }
            }
        }
        if (sources.isEmpty()) throw new IllegalArgumentException("No shader sources in ZIPs under " + directory);
        System.out.printf("[IrisPackParser] files=%d lines=%d chars=%d%n", sources.size(),
            sources.stream().mapToLong(s -> s.lines.size()).sum(), sources.stream().mapToLong(s -> s.text.length()).sum());
    }

    @Benchmark
    public void includes(Blackhole sink) {
        for (var source : sources) sink.consume(new FileNode(AbsolutePackPath.fromAbsolutePath(source.path), source.lines));
    }

    @Benchmark
    public void options(Blackhole sink) {
        for (var source : sources) sink.consume(new OptionAnnotatedSource(source.lines));
    }

    @Benchmark
    public void constants(Blackhole sink) {
        for (var source : sources) sink.consume(ConstDirectiveParser.findDirectives(source.text));
    }

    @Benchmark
    public void targets(Blackhole sink) {
        for (var source : sources) {
            sink.consume(CommentDirectiveParser.findDirective(source.text, CommentDirective.Type.DRAWBUFFERS));
            sink.consume(CommentDirectiveParser.findDirective(source.text, CommentDirective.Type.RENDERTARGETS));
        }
    }
}
