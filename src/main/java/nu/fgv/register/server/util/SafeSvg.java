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

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.regex.Pattern;

/**
 * SVG images, which are XML and could carry script: what counts as one, and whether one is safe to keep. The same
 * rules in every FGV application that takes SVG: no script, event handlers, {@code foreignObject} or other embedded
 * documents, no {@code javascript:} addresses, no references outside the image (only {@code #fragment} and raster
 * {@code data:} images), no DOCTYPE or entities, and UTF-8 only, so that nothing hides in another encoding. A stored SVG
 * is then served with {@link #CONTENT_SECURITY_POLICY}, or rasterised.
 *
 * @author Anders Jacobsson
 * @since 1.0
 */
public final class SafeSvg {

    public static final String MEDIA_TYPE = "image/svg+xml";
    /**
     * For an SVG served as is: opened on its own, it runs no script and loads nothing.
     */
    public static final String CONTENT_SECURITY_POLICY = "default-src 'none'; style-src 'unsafe-inline'; sandbox";

    private static final int SNIFF_BYTES = 4096;
    private static final Pattern ROOT = Pattern.compile(
            "^\\uFEFF?\\s*(<\\?xml[^>]*\\?>\\s*)?((<!--.*?-->|<!DOCTYPE[^>]*>)\\s*)*<svg[\\s>/]",
            Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
    private static final String REFERENCE_ALLOWED = "(?!#|data:image/(?:png|jpeg|gif|webp)[;,])";
    private static final Pattern ACTIVE_CONTENT = Pattern.compile(String.join("|",
            // DOCTYPE and entities: external entities, entity expansion
            "<!DOCTYPE", "<!ENTITY",
            // Script and embedded documents, with or without a namespace prefix
            "<\\s*(?:[\\w.-]+:)?(?:script|foreignObject|iframe|embed|object|handler|listener)\\b",
            "<\\?xml-stylesheet",
            // Event handlers, and animations that would set one or an address
            "\\son[\\w.-]+\\s*=",
            "attributeName\\s*=\\s*[\"']\\s*(?:[\\w.-]+:)?(?:on|href)",
            "(?:javascript|vbscript)\\s*:",
            // References outside the image: (xlink:)href and CSS url() other than #fragment and raster data, @import
            "\\b(?:[\\w.-]+:)?href\\s*=\\s*[\"']\\s*+" + REFERENCE_ALLOWED,
            "url\\s*\\(\\s*+['\"]?+\\s*+" + REFERENCE_ALLOWED,
            "@import"),
            Pattern.CASE_INSENSITIVE);
    private static final Pattern ENCODING = Pattern.compile("^\\uFEFF?\\s*<\\?xml[^>]*\\sencoding\\s*=\\s*[\"']\\s*(?!utf-8[\"']|us-ascii[\"'])",
            Pattern.CASE_INSENSITIVE);

    private SafeSvg() {
    }

    /**
     * Whether the content is an SVG image: an {@code <svg>} root, after an optional XML declaration, comments and
     * DOCTYPE.
     */
    public static boolean isSvg(final byte[] content) {
        return ROOT.matcher(new String(content, 0, Math.min(content.length, SNIFF_BYTES), StandardCharsets.UTF_8)).find();
    }

    /**
     * Whether an SVG image is safe to keep: valid UTF-8 and free of everything listed above.
     */
    public static boolean isSafe(final byte[] content) {
        final String text;

        try {
            text = StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(content))
                    .toString();
        } catch (final CharacterCodingException _) {
            return false;
        }
        return text.indexOf('\u0000') < 0 && !ENCODING.matcher(text).find() && !ACTIVE_CONTENT.matcher(text).find();
    }
}
