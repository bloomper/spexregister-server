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

package nu.fgv.register.server.spexare;

import nu.fgv.register.server.audit.AuditService;
import nu.fgv.register.server.audit.AuditedType;
import nu.fgv.register.server.audit.FieldChangeDto;
import nu.fgv.register.server.audit.RevisionDto;
import nu.fgv.register.server.util.AbstractIntegrationTest;
import org.hibernate.Hibernate;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.keycloak.admin.client.Keycloak;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.jdbc.JdbcTestUtils;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

import javax.imageio.ImageIO;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static nu.fgv.register.server.util.security.SecurityUtil.runAsSystem;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * @author Anders Jacobsson
 * @since 2.0
 */
class SpexareImageIntegrationTest extends AbstractIntegrationTest {

    private final SpexareService service;
    private final SpexareRepository repository;
    private final AuditService auditService;
    private final TransactionTemplate transactionTemplate;

    @SuppressWarnings("SpringJavaInjectionPointsAutowiringInspection")
    @Autowired
    public SpexareImageIntegrationTest(final JdbcClient jdbcClient,
                                       final Keycloak keycloakAdminClient,
                                       final String keycloakClientId,
                                       final ObjectMapper objectMapper,
                                       final SpexareService service,
                                       final SpexareRepository repository,
                                       final AuditService auditService,
                                       final TransactionTemplate transactionTemplate) {
        super(jdbcClient, keycloakAdminClient, keycloakClientId, objectMapper);
        this.service = service;
        this.repository = repository;
        this.auditService = auditService;
        this.transactionTemplate = transactionTemplate;
    }

    private static byte[] png(final Color color) throws IOException {
        final BufferedImage image = new BufferedImage(2, 2, BufferedImage.TYPE_INT_RGB);
        final ByteArrayOutputStream out = new ByteArrayOutputStream();

        image.setRGB(0, 0, color.getRGB());
        ImageIO.write(image, "png", out);
        return out.toByteArray();
    }

    @BeforeEach
    void setUp() {
        jdbcClient.sql("UPDATE spexare SET partner_id = NULL").update();
        JdbcTestUtils.deleteFromTables(jdbcClient, "spexare", "spexare_audit", "image", "image_audit");
    }

    @Test
    void should_not_load_the_image_with_the_spexare() throws IOException {
        final byte[] red = png(Color.RED);
        final UUID id = createWithImage(red);

        transactionTemplate.executeWithoutResult(_ -> {
            final Spexare spexare = repository.findByUuid(id).orElseThrow();

            assertThat(spexare.getImage()).isNotNull();
            assertThat(Hibernate.isInitialized(spexare.getImage())).isFalse();
            assertThat(spexare.isImagePresent()).isTrue();
        });
    }

    @Test
    void should_keep_a_replaced_image_in_the_history_and_restore_it() throws IOException {
        final byte[] red = png(Color.RED);
        final byte[] blue = png(Color.BLUE);
        final UUID id = createWithImage(red);
        final AtomicReference<List<RevisionDto>> revisions = new AtomicReference<>();

        runAsSystem(() -> {
            service.saveImage(id, blue);
            revisions.set(auditService.findRevisions(AuditedType.SPEXARE, String.valueOf(id)));
        });

        final List<RevisionDto> withImageChanges = revisions.get().stream()
                .filter(revision -> revision.changes().stream().anyMatch(change -> "image".equals(change.field())))
                .toList();

        assertThat(withImageChanges).hasSize(2);
        assertThat(withImageChanges.getFirst().changes())
                .filteredOn(change -> "image".equals(change.field()))
                .singleElement()
                .extracting(FieldChangeDto::binary)
                .isEqualTo(true);
        assertThat(jdbcClient.sql("SELECT COUNT(*) FROM image").query(Long.class).single()).isEqualTo(1L);

        final long firstImageRevision = withImageChanges.getLast().revision();

        runAsSystem(() -> {
            assertThat(auditService.findBinary(AuditedType.SPEXARE, String.valueOf(id), firstImageRevision, "image").content()).isEqualTo(red);

            auditService.restore(AuditedType.SPEXARE, String.valueOf(id), firstImageRevision, false);

            assertThat(service.getImage(id).getFirst()).isEqualTo(red);
        });
    }

    @Test
    void should_store_gif_and_webp_images_with_their_type() throws IOException {
        final BufferedImage image = new BufferedImage(2, 2, BufferedImage.TYPE_INT_RGB);
        final ByteArrayOutputStream gif = new ByteArrayOutputStream();
        final byte[] webp = java.util.Base64.getDecoder().decode("UklGRhoAAABXRUJQVlA4TA0AAAAvAAAAEAcQERGIiP4HAA==");

        ImageIO.write(image, "gif", gif);

        final UUID id = createWithImage(gif.toByteArray());

        runAsSystem(() -> {
            assertThat(service.getImage(id).getSecond()).isEqualTo("image/gif");
            service.saveImage(id, webp);
            assertThat(service.getImage(id).getSecond()).isEqualTo("image/webp");
            assertThat(service.getImage(id).getFirst()).isEqualTo(webp);
        });
    }

    @Test
    void should_store_tiff_as_png_and_heic_as_jpeg() throws IOException {
        final ByteArrayOutputStream tiff = new ByteArrayOutputStream();

        ImageIO.write(new BufferedImage(3, 2, BufferedImage.TYPE_INT_RGB), "tiff", tiff);

        final UUID id = createWithImage(tiff.toByteArray());

        runAsSystem(() -> {
            assertThat(service.getImage(id).getSecond()).isEqualTo("image/png");
            assertThat(service.getImage(id).getFirst()).startsWith(0x89, 'P', 'N', 'G');
        });

        final boolean heifConvert;

        try {
            heifConvert = new ProcessBuilder("heif-convert", "--version").redirectErrorStream(true).start().waitFor() == 0;
        } catch (final IOException | InterruptedException _) {
            return;
        }
        if (heifConvert) {
            final byte[] heic;

            try (java.io.InputStream in = java.util.Objects.requireNonNull(getClass().getResourceAsStream("/image.heic"))) {
                heic = in.readAllBytes();
            }
            runAsSystem(() -> {
                service.saveImage(id, heic);
                assertThat(service.getImage(id).getSecond()).isEqualTo("image/jpeg");
                assertThat(service.getImage(id).getFirst()).startsWith(0xFF, 0xD8, 0xFF);
            });
        }
    }

    @Test
    void should_refuse_an_svg_with_a_script() {
        final byte[] svg = "<svg xmlns=\"http://www.w3.org/2000/svg\"><script>alert(1)</script></svg>".getBytes(java.nio.charset.StandardCharsets.UTF_8);

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> createWithImage(svg))
                .isInstanceOf(nu.fgv.register.server.util.error.BadRequestException.class);
    }

    private UUID createWithImage(final byte[] image) {
        final AtomicReference<UUID> id = new AtomicReference<>();

        runAsSystem(() -> {
            final SpexareDto spexare = service.create(SpexareCreateDto.builder().firstName("Ada").lastName("Lovelace").deceased(false).published(true).build());

            service.saveImage(spexare.getId(), image);
            id.set(spexare.getId());
        });

        return id.get();
    }
}
