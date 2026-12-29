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

package nu.fgv.register.server.audit;

import nu.fgv.register.server.permission.PermissionGrant;
import nu.fgv.register.server.permission.PermissionGrantRepository;
import nu.fgv.register.server.permission.PermissionGrantScope;
import nu.fgv.register.server.security.policy.Permission;
import nu.fgv.register.server.settings.Type;
import nu.fgv.register.server.settings.TypeRepository;
import nu.fgv.register.server.settings.TypeType;
import nu.fgv.register.server.spexare.Spexare;
import nu.fgv.register.server.spexare.SpexareRepository;
import nu.fgv.register.server.spexare.SpexareService;
import nu.fgv.register.server.spexare.address.Address;
import nu.fgv.register.server.spexare.address.AddressRepository;
import nu.fgv.register.server.tag.Tag;
import nu.fgv.register.server.tag.TagRepository;
import nu.fgv.register.server.user.User;
import nu.fgv.register.server.user.UserRepository;
import nu.fgv.register.server.util.AbstractIntegrationTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.keycloak.admin.client.Keycloak;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.graphql.execution.ErrorType;
import org.springframework.graphql.test.tester.GraphQlTester;
import org.springframework.graphql.test.tester.HttpGraphQlTester;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.jdbc.JdbcTestUtils;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.test.web.servlet.client.RestTestClient;
import org.springframework.web.client.ApiVersionInserter;
import tools.jackson.databind.ObjectMapper;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static nu.fgv.register.server.util.security.SecurityUtil.runAsSystem;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Who may look back: administrators and editors in every record, a user only in their own spexare and what belongs to
 * it, however they may read the others.
 *
 * @author Anders Jacobsson
 * @since 2.0
 */
class AuditHistoryAccessIntegrationTest extends AbstractIntegrationTest {

    private static final String REMOVED_STREET = "Hemliga gatan 1";
    private static final String REVISIONS = "query r($type: AuditedType!, $id: ID!) { revisions(type: $type, id: $id) { revision changes { field oldValue newValue } } }";
    private static final String REVISION = "query r($id: ID!, $revision: Long!) { revision(type: SPEXARE, id: $id, revision: $revision) { revision } }";
    private static final String RELATED = "query r($id: ID!) { relatedRevisions(type: SPEXARE, id: $id, relatedType: ADDRESS) { revision changes { field newValue } } }";

    private final SpexareRepository spexareRepository;
    private final SpexareService spexareService;
    private final AddressRepository addressRepository;
    private final TypeRepository typeRepository;
    private final TagRepository tagRepository;
    private final UserRepository userRepository;
    private final PermissionGrantRepository grantRepository;
    @Value("${spring.graphql.http.path}")
    private String graphqlPath;
    private User user;

    @SuppressWarnings("SpringJavaInjectionPointsAutowiringInspection")
    @Autowired
    AuditHistoryAccessIntegrationTest(final JdbcClient jdbcClient,
                                      final Keycloak keycloakAdminClient,
                                      final String keycloakClientId,
                                      final ObjectMapper objectMapper,
                                      final SpexareRepository spexareRepository,
                                      final SpexareService spexareService,
                                      final AddressRepository addressRepository,
                                      final TypeRepository typeRepository,
                                      final TagRepository tagRepository,
                                      final UserRepository userRepository,
                                      final PermissionGrantRepository grantRepository) {
        super(jdbcClient, keycloakAdminClient, keycloakClientId, objectMapper);
        this.spexareRepository = spexareRepository;
        this.spexareService = spexareService;
        this.addressRepository = addressRepository;
        this.typeRepository = typeRepository;
        this.tagRepository = tagRepository;
        this.userRepository = userRepository;
        this.grantRepository = grantRepository;
    }

    @BeforeEach
    void setUp() {
        restTestClient = RestTestClient
                .bindToServer()
                .baseUrl("http://localhost:%s/api/revisions".formatted(localPort))
                .apiVersionInserter(ApiVersionInserter.useHeader("X-API-Version"))
                .build();

        jdbcClient.sql("UPDATE spexare SET partner_id = NULL").update();
        JdbcTestUtils.deleteFromTables(jdbcClient, "permission_grant", "user", "address", "spexare", "image", "tag",
                "permission_grant_audit", "user_audit", "address_audit", "spexare_audit", "image_audit", "tag_audit");

        final User account = new User();

        account.setExternalId(keycloakAdminClient.realm(keycloakRealm).users().search(TEST_USER).getFirst().getId());
        user = userRepository.save(account);
    }

    private Spexare spexare(final String firstName) {
        final Spexare spexare = new Spexare();

        spexare.setFirstName(firstName);
        spexare.setLastName("Testsson");
        spexare.setDeceased(false);
        spexare.setPublished(true);

        return spexareRepository.save(spexare);
    }

    private Spexare ownSpexare() {
        final Spexare spexare = spexare("Egon");

        user.setSpexare(spexare);
        user = userRepository.save(user);

        return spexare;
    }

    private Address address(final Spexare spexare, final String street) {
        final Type type = typeRepository.findAll().stream().filter(t -> t.getType() == TypeType.ADDRESS).findFirst().orElseThrow();
        final Address address = new Address();

        address.setSpexare(spexare);
        address.setType(type);
        address.setStreetAddress(street);

        return addressRepository.save(address);
    }

    /**
     * Gives the spexare an image and removes it again, which leaves it in the history alone.
     *
     * @return the revision it was added in
     */
    private long removedImage(final Spexare spexare) throws IOException {
        final ByteArrayOutputStream png = new ByteArrayOutputStream();

        ImageIO.write(new BufferedImage(2, 2, BufferedImage.TYPE_INT_RGB), "png", png);
        runAsSystem(() -> spexareService.saveImage(spexare.getUuid(), png.toByteArray()));

        final long revision = jdbcClient.sql("SELECT MAX(rev) FROM spexare_audit WHERE id = :id").param("id", spexare.getId()).query(Long.class).single();

        runAsSystem(() -> spexareService.deleteImage(spexare.getUuid()));

        return revision;
    }

    private HttpStatusCode get(final String token, final String uri, final Object... variables) {
        return restTestClient
                .get()
                .uri(uri, variables)
                .header(HttpHeaders.AUTHORIZATION, token)
                .apiVersion("1.0")
                .exchange()
                .returnResult(byte[].class)
                .getStatus();
    }

    private GraphQlTester.Response query(final String token, final String document, final Map<String, Object> variables) {
        return HttpGraphQlTester.create(WebTestClient.bindToServer()
                        .baseUrl("http://localhost:%s%s".formatted(localPort, graphqlPath))
                        .defaultHeader(HttpHeaders.AUTHORIZATION, token)
                        .build())
                .document(document)
                .variables(variables)
                .execute();
    }

    private void assertForbidden(final GraphQlTester.Response response) {
        response.errors().satisfy(errors -> assertThat(errors)
                .anyMatch(error -> ErrorType.FORBIDDEN.toString().equals(String.valueOf(error.getExtensions().get("classification")))));
    }

    private void assertRestHistory(final String token, final Spexare spexare, final Address kept, final long imageRevision, final HttpStatus expected) {
        assertThat(get(token, "/SPEXARE/{id}", spexare.getUuid())).isEqualTo(expected);
        assertThat(get(token, "/SPEXARE/{id}/{revision}", spexare.getUuid(), imageRevision)).isEqualTo(expected);
        assertThat(get(token, "/SPEXARE/{id}/{revision}/binary/image", spexare.getUuid(), imageRevision)).isEqualTo(expected);
        assertThat(get(token, "/SPEXARE/{id}/related/ADDRESS", spexare.getUuid())).isEqualTo(expected);
        assertThat(get(token, "/ADDRESS/{id}", kept.getUuid())).isEqualTo(expected);
    }

    @Test
    void should_refuse_a_member_the_history_of_a_published_spexare_they_may_read() throws IOException {
        ownSpexare();

        final Spexare other = spexare("Olle");
        final Address kept = address(other, "Storgatan 1");

        addressRepository.delete(address(other, REMOVED_STREET));

        final long imageRevision = removedImage(other);
        final String token = obtainUserAccessToken();

        query(token, "query s($id: ID!) { spexare(id: $id) { firstName } }", Map.of("id", other.getUuid())).errors().verify()
                .path("spexare.firstName").entity(String.class).isEqualTo("Olle");
        assertRestHistory(token, other, kept, imageRevision, HttpStatus.FORBIDDEN);
        assertForbidden(query(token, REVISIONS, Map.of("type", "SPEXARE", "id", other.getUuid())));
        assertForbidden(query(token, REVISIONS, Map.of("type", "ADDRESS", "id", kept.getUuid())));
        assertForbidden(query(token, REVISION, Map.of("id", other.getUuid(), "revision", imageRevision)));
        assertForbidden(query(token, RELATED, Map.of("id", other.getUuid())));
    }

    @Test
    void should_give_a_member_the_history_of_their_own_spexare() throws IOException {
        final Spexare own = ownSpexare();
        final Address kept = address(own, "Storgatan 1");

        addressRepository.delete(address(own, REMOVED_STREET));

        final long imageRevision = removedImage(own);
        final String token = obtainUserAccessToken();

        assertRestHistory(token, own, kept, imageRevision, HttpStatus.OK);
        query(token, REVISIONS, Map.of("type", "SPEXARE", "id", own.getUuid())).errors().verify()
                .path("revisions").entityList(Object.class).hasSizeGreaterThan(1);
        query(token, REVISION, Map.of("id", own.getUuid(), "revision", imageRevision)).errors().verify();
        query(token, RELATED, Map.of("id", own.getUuid())).errors().verify()
                .path("relatedRevisions[*].changes[*].newValue").entityList(String.class).contains(REMOVED_STREET);
    }

    @Test
    void should_refuse_a_member_the_history_of_their_partner_and_of_a_spexare_granted_to_them() throws IOException {
        final Spexare own = ownSpexare();
        final Spexare partner = spexare("Petra");
        final Spexare granted = spexare("Greta");

        own.setPartner(partner);
        partner.setPartner(own);
        spexareRepository.saveAll(List.of(own, partner));

        final PermissionGrant grant = new PermissionGrant();

        grant.setUser(user);
        grant.setPermission(Permission.ADMINISTRATION);
        grant.setScope(PermissionGrantScope.SPEXARE);
        grant.setSpexare(granted);
        grantRepository.save(grant);

        for (final Spexare other : List.of(partner, granted)) {
            final Address kept = address(other, "Storgatan 1");

            assertRestHistory(obtainUserAccessToken(), other, kept, removedImage(other), HttpStatus.FORBIDDEN);
        }
    }

    @Test
    void should_refuse_a_member_the_history_of_everything_that_is_no_spexare() {
        ownSpexare();

        final Tag tag = new Tag();

        tag.setName("Hedersmedlem");

        final UUID id = tagRepository.save(tag).getUuid();
        final String type = typeRepository.findAll().getFirst().getId();
        final String token = obtainUserAccessToken();

        assertForbidden(query(token, REVISIONS, Map.of("type", "TAG", "id", id)));
        assertForbidden(query(token, REVISIONS, Map.of("type", "TYPE", "id", type)));
        query(obtainEditorAccessToken(), REVISIONS, Map.of("type", "TAG", "id", id)).errors().verify();
        query(obtainEditorAccessToken(), REVISIONS, Map.of("type", "TYPE", "id", type)).errors().verify();
    }

    @Test
    void should_give_editors_and_administrators_the_history_of_every_spexare() throws IOException {
        final Spexare spexare = spexare("Olle");
        final Address kept = address(spexare, "Storgatan 1");

        addressRepository.delete(address(spexare, REMOVED_STREET));

        final long imageRevision = removedImage(spexare);

        for (final String token : List.of(obtainEditorAccessToken(), obtainAdminAccessToken())) {
            assertRestHistory(token, spexare, kept, imageRevision, HttpStatus.OK);
            query(token, RELATED, Map.of("id", spexare.getUuid())).errors().verify()
                    .path("relatedRevisions[*].changes[*].newValue").entityList(String.class).contains(REMOVED_STREET);
        }
    }
}
