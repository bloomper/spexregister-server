/*
 * Copyright 2024 the original author or authors.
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

import nu.fgv.register.server.util.error.BadRequestException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.util.ResourceUtils;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * @author Anders Jacobsson
 * @since 2.0
 */
class FileUtilTest {

    @Test
    void should_detect_image_type_from_content() throws Exception {
        final byte[] png = Files.readAllBytes(ResourceUtils.getFile("classpath:test.png").toPath());

        assertThat(FileUtil.requireSupportedImageMimeType(png), is("image/png"));
    }

    @Test
    void should_detect_gif_and_webp_from_content() {
        final byte[] gif = {'G', 'I', 'F', '8', '9', 'a', 1, 0, 1, 0, (byte) 0x80, 0, 0, 0, 0, 0, (byte) 0xFF, (byte) 0xFF, (byte) 0xFF,
                0x21, (byte) 0xF9, 4, 1, 0, 0, 0, 0, 0x2C, 0, 0, 0, 0, 1, 0, 1, 0, 0, 2, 2, 0x44, 1, 0, 0x3B};
        final byte[] webp = java.util.Base64.getDecoder().decode("UklGRhoAAABXRUJQVlA4TA0AAAAvAAAAEAcQERGIiP4HAA==");

        assertThat(FileUtil.requireSupportedImageMimeType(gif), is("image/gif"));
        assertThat(FileUtil.requireSupportedImageMimeType(webp), is("image/webp"));
    }

    @Test
    void should_reject_a_riff_container_that_is_not_webp() {
        final byte[] wave = "RIFF\u0024\u0000\u0000\u0000WAVEfmt ".getBytes(StandardCharsets.US_ASCII);

        assertThrows(BadRequestException.class, () -> FileUtil.requireSupportedImageMimeType(wave));
    }

    @Test
    void should_reject_html_content() {
        final byte[] html = "<html><body><script>alert(1)</script></body></html>".getBytes(StandardCharsets.UTF_8);

        assertThrows(BadRequestException.class, () -> FileUtil.requireSupportedImageMimeType(html));
    }

    @Test
    void should_detect_svg_content() {
        final byte[] svg = "<?xml version=\"1.0\"?>\n<!-- logo -->\n<svg xmlns=\"http://www.w3.org/2000/svg\"><rect width=\"1\" height=\"1\" style=\"fill:red\"/></svg>".getBytes(StandardCharsets.UTF_8);

        assertThat(FileUtil.requireSupportedImageMimeType(svg), is("image/svg+xml"));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "<?xml version=\"1.0\"?><svg xmlns=\"http://www.w3.org/2000/svg\" onload=\"alert(1)\"/>",
            "<svg xmlns=\"http://www.w3.org/2000/svg\"><script>alert(1)</script></svg>",
            "<svg xmlns=\"http://www.w3.org/2000/svg\"><a href=\"javascript:alert(1)\"><rect/></a></svg>",
            "<svg xmlns=\"http://www.w3.org/2000/svg\"><foreignObject><body/></foreignObject></svg>",
            "<svg xmlns=\"http://www.w3.org/2000/svg\"><image href=\"https://example.com/tracker.png\"/></svg>",
            "<?xml version=\"1.0\"?><!DOCTYPE svg [<!ENTITY x SYSTEM \"file:///etc/passwd\">]><svg>&x;</svg>"
    })
    void should_reject_svg_with_active_content(final String svg) {
        final byte[] content = svg.getBytes(StandardCharsets.UTF_8);

        assertThrows(BadRequestException.class, () -> FileUtil.requireSupportedImageMimeType(content));
    }

    @Test
    void should_detect_tiff_and_heic_from_content() throws Exception {
        assertThat(FileUtil.requireSupportedImageMimeType(ImageConversionTest.tiff(2, 2)), is("image/tiff"));
        assertThat(FileUtil.requireSupportedImageMimeType(ImageConversionTest.heic()), is("image/heic"));
    }

    @Test
    void should_store_tiff_as_png() throws Exception {
        final FileUtil.WebImage image = FileUtil.requireWebImage(ImageConversionTest.tiff(3, 2));

        assertThat(image.mimeType(), is("image/png"));
        assertThat(javax.imageio.ImageIO.read(new java.io.ByteArrayInputStream(image.content())).getWidth(), is(3));
    }

    @Test
    void should_store_heic_as_jpeg() throws Exception {
        org.junit.jupiter.api.Assumptions.assumeTrue(ImageConversionTest.installed("heif-convert"), "heif-convert is not installed");

        final FileUtil.WebImage image = FileUtil.requireWebImage(ImageConversionTest.heic());

        assertThat(image.mimeType(), is("image/jpeg"));
        assertThat(javax.imageio.ImageIO.read(new java.io.ByteArrayInputStream(image.content())).getWidth(), is(32));
    }

    @Test
    void should_store_png_and_svg_as_they_are() throws Exception {
        final byte[] png = Files.readAllBytes(ResourceUtils.getFile("classpath:test.png").toPath());
        final byte[] svg = "<svg xmlns=\"http://www.w3.org/2000/svg\"><rect width=\"1\" height=\"1\"/></svg>".getBytes(StandardCharsets.UTF_8);

        assertThat(FileUtil.requireWebImage(png).content(), is(png));
        assertThat(FileUtil.requireWebImage(svg).mimeType(), is("image/svg+xml"));
        assertThat(FileUtil.requireWebImage(svg).content(), is(svg));
    }

    @Test
    void should_reject_a_broken_tiff() {
        final byte[] broken = "II*\u0000\u0008\u0000\u0000\u0000".getBytes(StandardCharsets.ISO_8859_1);

        assertThrows(BadRequestException.class, () -> FileUtil.requireWebImage(broken));
    }

    @Test
    void should_reject_empty_content() {
        assertThrows(BadRequestException.class, () -> FileUtil.requireSupportedImageMimeType(new byte[0]));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "file:///etc/passwd",
            "ftp://93.184.216.34/image.png",
            "http://127.0.0.1/image.png",
            "http://10.0.0.5/image.png",
            "http://192.168.1.1/image.png",
            "http://169.254.169.254/latest/meta-data",
            "http://[::1]/image.png",
            "http://[fd00::1]/image.png",
            "http://0.0.0.0/image.png",
            "not a url"
    })
    void should_refuse_to_download_from_anything_but_a_public_http_host(final String url) {
        assertThrows(BadRequestException.class, () -> FileUtil.requirePublicHttpUri(url));
    }

    @Test
    void should_allow_a_public_http_host() {
        assertThat(FileUtil.requirePublicHttpUri("https://93.184.216.34/image.png").getHost(), is("93.184.216.34"));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "/api/spexare/1/image",
            "https://register-api.example.org/api/spexare/1/image",
            "HTTPS://Register-Api.Example.org:443/api/spex/2/poster"
    })
    void should_treat_relative_and_own_origin_urls_as_local(final String url) {
        assertThat(FileUtil.isLocalUrl(url, "https://register-api.example.org/api"), is(true));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "http://register-api.example.org/api/spexare/1/image",
            "https://register-api.example.org:8443/api/spexare/1/image",
            "https://register-api.example.org.evil.example/api/spexare/1/image",
            "//evil.example/api/spexare/1/image",
            "https://evil.example/image.png",
            "image.png",
            "not a url"
    })
    void should_treat_other_urls_as_external(final String url) {
        assertThat(FileUtil.isLocalUrl(url, "https://register-api.example.org/api"), is(false));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "/api/spexare/1/image",
            "http://api:8080/api/spexare/1/image"
    })
    void should_rebase_urls_onto_the_public_base_url(final String url) {
        assertThat(FileUtil.toPublicUrl(url, "https://register-api.example.org/api"), is("https://register-api.example.org/api/spexare/1/image"));
    }
}
