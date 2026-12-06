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

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Objects;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Turning TIFF, HEIC and SVG into images a browser shows. HEIC and SVG need libheif's and librsvg's tools, as in the
 * server's image; without them those tests are skipped, except in CI, where they fail.
 *
 * @author Anders Jacobsson
 * @since 1.0
 */
class ImageConversionTest {

    /**
     * Whether a tool is on the path. CI installs them (.github/workflows/build.yml), so there a missing one fails the
     * test that needs it rather than skipping it; elsewhere that test is skipped.
     */
    static boolean installed(final String tool) {
        final String path = System.getenv("PATH");
        final boolean found = path != null && Arrays.stream(path.split(File.pathSeparator))
                .anyMatch(folder -> Files.isExecutable(Path.of(folder, tool)));

        if (!found && System.getenv("CI") != null) {
            throw new AssertionError(tool + " is not installed, but CI must run the tests that need it");
        }
        return found;
    }

    /**
     * A 32 × 16 HEIC made with libheif.
     */
    static byte[] heic() throws IOException {
        try (InputStream in = Objects.requireNonNull(ImageConversionTest.class.getResourceAsStream("/image.heic"))) {
            return in.readAllBytes();
        }
    }

    static byte[] tiff(final int width, final int height) throws IOException {
        final ByteArrayOutputStream out = new ByteArrayOutputStream();

        ImageIO.write(new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB), "tiff", out);
        return out.toByteArray();
    }

    private static BufferedImage read(final byte[] content) throws IOException {
        return ImageIO.read(new ByteArrayInputStream(content));
    }

    @Test
    void tiffAndHeifAreKnownByTheirContent() throws IOException {
        assertThat(ImageConversion.isTiff(tiff(2, 2))).isTrue();
        assertThat(ImageConversion.isTiff("MM\u0000*\u0000\u0000\u0000\u0008".getBytes(StandardCharsets.ISO_8859_1))).isTrue();
        assertThat(ImageConversion.isTiff("II*".getBytes(StandardCharsets.ISO_8859_1))).isFalse();
        assertThat(ImageConversion.isHeif(heic())).isTrue();
        assertThat(ImageConversion.isHeif("\u0000\u0000\u0000\u0018ftypisom\u0000\u0000\u0000\u0000".getBytes(StandardCharsets.ISO_8859_1)))
                .as("an MP4 video").isFalse();
    }

    @Test
    void aTiffBecomesAPng() throws IOException {
        final byte[] png = ImageConversion.tiffToPng(tiff(3, 2));

        assertThat(png).startsWith(0x89, 'P', 'N', 'G');
        assertThat(read(png).getWidth()).isEqualTo(3);
        assertThat(read(png).getHeight()).isEqualTo(2);
    }

    @Test
    void aBrokenTiffIsAnError() {
        assertThatThrownBy(() -> ImageConversion.tiffToPng("II*\u0000\u0008\u0000\u0000\u0000".getBytes(StandardCharsets.ISO_8859_1)))
                .isInstanceOf(IOException.class);
    }

    @Test
    void aHeicBecomesAJpeg() throws IOException {
        Assumptions.assumeTrue(installed("heif-convert"), "heif-convert is not installed");

        final byte[] jpeg = ImageConversion.heifToJpeg(heic());

        assertThat(jpeg).startsWith(0xFF, 0xD8, 0xFF);
        assertThat(read(jpeg).getWidth()).isEqualTo(32);
        assertThat(read(jpeg).getHeight()).isEqualTo(16);
    }

    @Test
    void aBrokenHeicIsAnError() {
        Assumptions.assumeTrue(installed("heif-convert"), "heif-convert is not installed");

        assertThatThrownBy(() -> ImageConversion.heifToJpeg("\u0000\u0000\u0000\u0018ftypheic\u0000\u0000\u0000\u0000"
                .getBytes(StandardCharsets.ISO_8859_1))).isInstanceOf(IOException.class);
    }

    @Test
    void anSvgIsDrawnAsAPngOfTheWidthAsked() throws IOException {
        Assumptions.assumeTrue(installed("rsvg-convert"), "rsvg-convert is not installed");

        final byte[] png = ImageConversion.svgToPng(("<svg xmlns=\"http://www.w3.org/2000/svg\" viewBox=\"0 0 20 10\">"
                + "<rect width=\"20\" height=\"10\" fill=\"red\"/></svg>").getBytes(StandardCharsets.UTF_8), 200);

        assertThat(read(png).getWidth()).isEqualTo(200);
        assertThat(read(png).getHeight()).isEqualTo(100);
    }
}
