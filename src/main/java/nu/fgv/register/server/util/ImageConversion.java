/*
 * Copyright 2026 the original author or authors.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package nu.fgv.register.server.util;

import org.jspecify.annotations.Nullable;

import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Iterator;
import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

/**
 * Turns images a browser cannot show into ones it can, the same way in every FGV application: TIFF into PNG with
 * ImageIO, HEIC/HEIF into JPEG with libheif's {@code heif-convert}, and SVG into PNG with librsvg's
 * {@code rsvg-convert} where a raster is needed. The tools are in the server's base image; a missing tool, a broken
 * file or one that takes too long is an {@link IOException}.
 *
 * @author Anders Jacobsson
 * @since 1.0
 */
public final class ImageConversion {

    public static final String TIFF = "image/tiff";
    public static final String HEIC = "image/heic";

    static final long TIMEOUT_SECONDS = 60;
    /**
     * The largest TIFF converted; a small file declaring a huge image must not exhaust memory.
     */
    static final long MAX_PIXELS = 100_000_000L;
    private static final Set<String> HEIF_BRANDS = Set.of("heic", "heix", "hevc", "hevx", "heim", "heis", "mif1", "msf1");

    private ImageConversion() {
    }

    /**
     * Whether the content is a TIFF image, little- or big-endian.
     */
    public static boolean isTiff(final byte[] content) {
        return content.length >= 4 && (content[0] == 'I' && content[1] == 'I' && content[2] == '*' && content[3] == 0
                || content[0] == 'M' && content[1] == 'M' && content[2] == 0 && content[3] == '*');
    }

    /**
     * Whether the content is a HEIC or other HEIF image, by the brand of its {@code ftyp} box.
     */
    public static boolean isHeif(final byte[] content) {
        return content.length >= 12 && content[4] == 'f' && content[5] == 't' && content[6] == 'y' && content[7] == 'p'
                && HEIF_BRANDS.contains(new String(content, 8, 4, StandardCharsets.US_ASCII));
    }

    /**
     * The first image of a TIFF as a PNG.
     */
    public static byte[] tiffToPng(final byte[] tiff) throws IOException {
        try (ImageInputStream in = ImageIO.createImageInputStream(new ByteArrayInputStream(tiff))) {
            final Iterator<ImageReader> readers = in == null ? null : ImageIO.getImageReaders(in);

            if (readers == null || !readers.hasNext()) {
                throw new IOException("No reader for the TIFF image");
            }

            final ImageReader reader = readers.next();
            final BufferedImage image;

            try {
                reader.setInput(in, true, true);
                if ((long) reader.getWidth(0) * reader.getHeight(0) > MAX_PIXELS) {
                    throw new IOException("The image is too large: %d × %d pixels".formatted(reader.getWidth(0), reader.getHeight(0)));
                }
                image = reader.read(0);
            } finally {
                reader.dispose();
            }

            final ByteArrayOutputStream out = new ByteArrayOutputStream();

            if (!ImageIO.write(image, "png", out)) {
                throw new IOException("Could not write the TIFF image as PNG");
            }
            return out.toByteArray();
        }
    }

    /**
     * The primary image of a HEIC/HEIF as a JPEG, turned as the file says.
     */
    public static byte[] heifToJpeg(final byte[] heif) throws IOException {
        return convert(heif, "image.heic", "image.jpg", (in, out) -> List.of("heif-convert", "-q", "90", in.toString(), out.toString()));
    }

    /**
     * An SVG drawn as a PNG that fits in {@code width} × 2·{@code width} pixels. The SVG must already have been found
     * safe: it references nothing outside itself.
     */
    public static byte[] svgToPng(final byte[] svg, final int width) throws IOException {
        return convert(svg, "image.svg", "image.png", (in, out) -> List.of("rsvg-convert", "--width", Integer.toString(width),
                "--height", Integer.toString(2 * width), "--keep-aspect-ratio", "--format", "png", "--output", out.toString(), in.toString()));
    }

    private static byte[] convert(final byte[] content, final String inName, final String outName, final Command command) throws IOException {
        final Path folder = Files.createTempDirectory("image-conversion");

        try {
            final Path in = folder.resolve(inName);
            final Path out = folder.resolve(outName);
            final List<String> arguments = command.arguments(in, out);
            final Process process;

            Files.write(in, content);
            try {
                process = new ProcessBuilder(arguments)
                        .directory(folder.toFile())
                        .redirectErrorStream(true)
                        .redirectOutput(folder.resolve("output.log").toFile())
                        .start();
            } catch (final IOException e) {
                throw new IOException(arguments.getFirst() + " is not installed", e);
            }
            try {
                if (!process.waitFor(TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                    process.destroyForcibly();
                    throw new IOException(arguments.getFirst() + " took more than " + TIMEOUT_SECONDS + " seconds");
                }
            } catch (final InterruptedException e) {
                process.destroyForcibly();
                Thread.currentThread().interrupt();
                throw new IOException("Interrupted while converting the image", e);
            }

            final @Nullable Path result = Files.isRegularFile(out) ? out : firstOutput(folder, outName);

            if (process.exitValue() != 0 || result == null || Files.size(result) == 0) {
                throw new IOException("%s could not convert the image (exit %d): %s".formatted(arguments.getFirst(), process.exitValue(),
                        Files.readString(folder.resolve("output.log"), StandardCharsets.UTF_8).strip()));
            }
            return Files.readAllBytes(result);
        } finally {
            try (Stream<Path> files = Files.walk(folder)) {
                for (final Path file : files.sorted(Comparator.reverseOrder()).toList()) {
                    Files.deleteIfExists(file);
                }
            }
        }
    }

    /**
     * Older {@code heif-convert} names its output {@code image-1.jpg} and so on when a file holds several images.
     */
    private static @Nullable Path firstOutput(final Path folder, final String outName) throws IOException {
        final int dot = outName.lastIndexOf('.');
        final String prefix = outName.substring(0, dot) + "-";
        final String suffix = outName.substring(dot);
        final List<Path> candidates = new ArrayList<>();

        try (Stream<Path> files = Files.list(folder)) {
            files.filter(file -> file.getFileName().toString().startsWith(prefix) && file.getFileName().toString().endsWith(suffix))
                    .forEach(candidates::add);
        }
        return candidates.stream().min(Comparator.comparing(file -> file.getFileName().toString())).orElse(null);
    }

    @FunctionalInterface
    private interface Command {
        List<String> arguments(Path in, Path out);
    }
}
