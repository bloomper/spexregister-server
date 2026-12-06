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

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * What counts as an SVG image, and which are safe to keep.
 *
 * @author Anders Jacobsson
 * @since 1.0
 */
class SafeSvgTest {

    static final String SAFE = """
            <?xml version="1.0" encoding="UTF-8"?>
            <!-- logo -->
            <svg xmlns="http://www.w3.org/2000/svg" xmlns:xlink="http://www.w3.org/1999/xlink" viewBox="0 0 10 10">
              <defs><linearGradient id="g"><stop offset="0" stop-color="red"/></linearGradient></defs>
              <style>rect { fill: url(#g); }</style>
              <rect width="10" height="10" style="fill:url('#g')"/>
              <use xlink:href="#g"/>
              <image href="data:image/png;base64,iVBORw0KGgo="/>
              <a href="#top"><text>FGV</text></a>
            </svg>
            """;

    private static byte[] utf8(final String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    @Test
    void anSvgRootIsAnSvg() {
        assertThat(SafeSvg.isSvg(utf8(SAFE))).isTrue();
        assertThat(SafeSvg.isSvg(utf8("<svg width=\"1\"/>"))).isTrue();
        assertThat(SafeSvg.isSvg(utf8("<html><svg/></html>"))).isFalse();
        assertThat(SafeSvg.isSvg(new byte[]{(byte) 0x89, 'P', 'N', 'G'})).isFalse();
    }

    @Test
    void aPlainDrawingIsSafe() {
        assertThat(SafeSvg.isSafe(utf8(SAFE))).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "<svg xmlns=\"http://www.w3.org/2000/svg\"><script>alert(1)</script></svg>",
            "<svg xmlns=\"http://www.w3.org/2000/svg\"><svg:script>alert(1)</svg:script></svg>",
            "<svg xmlns=\"http://www.w3.org/2000/svg\" onload=\"alert(1)\"/>",
            "<svg xmlns=\"http://www.w3.org/2000/svg\"><rect onclick='alert(1)'/></svg>",
            "<svg xmlns=\"http://www.w3.org/2000/svg\"><foreignObject><body/></foreignObject></svg>",
            "<svg xmlns=\"http://www.w3.org/2000/svg\"><a href=\"javascript:alert(1)\"><rect/></a></svg>",
            "<svg xmlns=\"http://www.w3.org/2000/svg\"><a href=\"&#106;avascript:alert(1)\"><rect/></a></svg>",
            "<svg xmlns=\"http://www.w3.org/2000/svg\"><image xlink:href=\"https://example.com/x.png\"/></svg>",
            "<svg xmlns=\"http://www.w3.org/2000/svg\"><image href=\"file:///etc/passwd\"/></svg>",
            "<svg xmlns=\"http://www.w3.org/2000/svg\"><image href=\"data:image/svg+xml;base64,PHN2Zz4=\"/></svg>",
            "<svg xmlns=\"http://www.w3.org/2000/svg\"><use href=\"other.svg#a\"/></svg>",
            "<svg xmlns=\"http://www.w3.org/2000/svg\"><rect style=\"fill:url(https://example.com/a)\"/></svg>",
            "<svg xmlns=\"http://www.w3.org/2000/svg\"><style>@import 'https://example.com/a.css';</style></svg>",
            "<svg xmlns=\"http://www.w3.org/2000/svg\"><set attributeName=\"href\" to=\"javascript:alert(1)\"/></svg>",
            "<?xml version=\"1.0\"?><!DOCTYPE svg [<!ENTITY x SYSTEM \"file:///etc/passwd\">]><svg>&x;</svg>",
            "<?xml version=\"1.0\"?><?xml-stylesheet href=\"https://example.com/a.css\"?><svg/>",
            "<?xml version=\"1.0\" encoding=\"UTF-7\"?><svg/>",
            "<svg xmlns=\"http://www.w3.org/2000/svg\"><iframe src=\"https://example.com\"/></svg>"
    })
    void activeContentAndExternalReferencesAreNotSafe(final String svg) {
        assertThat(SafeSvg.isSafe(utf8(svg))).as(svg).isFalse();
    }

    @Test
    void onlyUtf8IsSafe() {
        assertThat(SafeSvg.isSafe("<svg/>".getBytes(StandardCharsets.UTF_16))).isFalse();
        assertThat(SafeSvg.isSafe(new byte[]{'<', 's', 'v', 'g', (byte) 0xC3, '/', '>'})).isFalse();
    }
}
