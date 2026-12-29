package nu.fgv.register.server.sync;

import nu.fgv.register.server.spexare.activity.task.actor.ActorCharacterService;
import nu.fgv.register.server.util.AbstractIntegrationTest;
import nu.fgv.register.server.util.BaseDataFixtures;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.keycloak.admin.client.Keycloak;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.core.io.ClassPathResource;
import org.springframework.graphql.test.tester.HttpGraphQlTester;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.reactive.function.BodyInserters;
import org.springframework.web.reactive.function.client.WebClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Spexregister's copy of base data, written only by the sync of Spexipedia's change feed, and the SPEXIPEDIA role that
 * Spexipedia reads people with (spexregister-spec, docs/base-data-and-memberships.md, sections 2, 3, 4 and 6).
 */
class SyncIntegrationTest extends AbstractIntegrationTest {

    private static final String UNLINKED = """
            query($first: Int, $after: String, $sort: [String]) {
                actorUnlinkedPaged(first: $first, after: $after, sort: $sort) {
                    totalCount
                    pageInfo { hasNextPage endCursor }
                    edges { node {
                        id role activityId taskActivityId
                        vocal { id } spexare { id firstName } spex { id year title } task { name }
                    } }
                }
            }""";

    private final SyncService sync;
    private final ActorCharacterService actorCharacterService;
    private BaseDataFixtures fixtures;
    @Value("${spring.security.oauth2.resourceserver.jwt.issuer-uri}")
    private String issuerUri;
    @Value("${spring.graphql.http.path}")
    private String graphqlPath;

    @Autowired
    SyncIntegrationTest(final JdbcClient jdbcClient, final Keycloak keycloakAdminClient, final String keycloakClientId,
                        final ObjectMapper objectMapper, final SyncService sync, final ActorCharacterService actorCharacterService) {
        super(jdbcClient, keycloakAdminClient, keycloakClientId, objectMapper);
        this.sync = sync;
        this.actorCharacterService = actorCharacterService;
    }

    @BeforeEach
    void setUp() {
        for (final String table : List.of("actor", "task_activity", "spex_activity", "activity", "address", "spexare",
                "spex_character", "task", "task_category")) {
            jdbcClient.sql("DELETE FROM " + table).update();
        }
        jdbcClient.sql("UPDATE spex SET parent_id = NULL").update();
        jdbcClient.sql("DELETE FROM permission_grant").update();
        jdbcClient.sql("DELETE FROM spex").update();
        jdbcClient.sql("DELETE FROM spex_details").update();
        jdbcClient.sql("DELETE FROM spex_category").update();
        fixtures = new BaseDataFixtures(sync);
    }

    private HttpGraphQlTester graphQl(final String authorization) {
        return HttpGraphQlTester.create(WebTestClient.bindToServer()
                .baseUrl("http://localhost:%s%s".formatted(localPort, graphqlPath))
                .defaultHeader(HttpHeaders.AUTHORIZATION, authorization)
                .build());
    }

    private long key(final String table, final UUID id) {
        return jdbcClient.sql("SELECT id FROM " + table + " WHERE uuid = :u").param("u", id.toString()).query(Long.class).single();
    }

    private long spexare(final String first, final String nickname, final boolean published) {
        jdbcClient.sql("""
                        INSERT INTO spexare (uuid, first_name, last_name, nick_name, deceased, published, created_by, created_at, version)
                        VALUES (UUID(), :f, 'Testsson', :n, 0, :p, 'test', NOW(), 0)""")
                .param("f", first).param("n", nickname).param("p", published).update();
        return jdbcClient.sql("SELECT id FROM spexare WHERE first_name = :f").param("f", first).query(Long.class).single();
    }

    private long activity(final long spexare, final UUID spex) {
        jdbcClient.sql("INSERT INTO activity (uuid, spexare_id, created_by, created_at, version) VALUES (UUID(), :s, 'test', NOW(), 0)")
                .param("s", spexare).update();

        final long activity = jdbcClient.sql("SELECT MAX(id) FROM activity").query(Long.class).single();

        jdbcClient.sql("INSERT INTO spex_activity (uuid, activity_id, spex_id, created_by, created_at, version) VALUES (UUID(), :a, :s, 'test', NOW(), 0)")
                .param("a", activity).param("s", key("spex", spex)).update();
        return activity;
    }

    private long actor(final long activity, final UUID task, final String role) {
        jdbcClient.sql("INSERT INTO task_activity (uuid, activity_id, task_id, created_by, created_at, version) VALUES (UUID(), :a, :t, 'test', NOW(), 0)")
                .param("a", activity).param("t", key("task", task)).update();

        final long taskActivity = jdbcClient.sql("SELECT MAX(id) FROM task_activity").query(Long.class).single();

        jdbcClient.sql("INSERT INTO actor (uuid, task_activity_id, vocal_id, role, created_by, created_at, version) VALUES (UUID(), :t, 'UNKNOWN', :r, 'test', NOW(), 0)")
                .param("t", taskActivity).param("r", role).update();
        return jdbcClient.sql("SELECT MAX(id) FROM actor").query(Long.class).single();
    }

    @Test
    void should_keep_spexipedias_ids_and_share_an_originals_title_with_its_revivals() {
        final UUID category = fixtures.spexCategory("Chalmersspexet", "1948");
        final UUID original = fixtures.spex("1984", "Lasse-Maja", category);
        final UUID revival = fixtures.revival(original, "2013", "Lasse-Maja");

        sync.applyAll(List.of(new FeedChange("100", "SPEX", original, "UPSERT", null, null,
                new FeedChange.Spex(original, "1984", "Lasse-Maja!", category, null, "https://spexipedia.test/media/p.jpg", false), null, null, null)));

        graphQl(obtainUserAccessToken())
                .document("query($id: ID!) { spex(id: $id) { title year revival posterUrl retired category { name } revivals { id year } } }")
                .variable("id", original).execute().errors().verify()
                .path("spex.title").entity(String.class).isEqualTo("Lasse-Maja!")
                .path("spex.posterUrl").entity(String.class).isEqualTo("https://spexipedia.test/media/p.jpg")
                .path("spex.category.name").entity(String.class).isEqualTo("Chalmersspexet")
                .path("spex.revivals[0].id").entity(String.class).isEqualTo(revival.toString())
                .path("spex.revivals[0].year").entity(String.class).isEqualTo("2013");
        graphQl(obtainUserAccessToken()).document("query($id: ID!) { spex(id: $id) { title revival } }").variable("id", revival).execute()
                .path("spex.title").entity(String.class).isEqualTo("Lasse-Maja!")
                .path("spex.revival").entity(Boolean.class).isEqualTo(true);
    }

    @Test
    void should_mark_a_retired_record_and_keep_it() {
        final UUID spex = fixtures.spex("1999", "Felregistrerat", null);

        sync.applyAll(List.of(new FeedChange("100", "SPEX", spex, "RETIRE", null, null,
                new FeedChange.Spex(spex, "1999", "Felregistrerat", null, null, null, true), null, null, null)));

        graphQl(obtainUserAccessToken()).document("query($id: ID!) { spex(id: $id) { retired } }").variable("id", spex).execute()
                .path("spex.retired").entity(Boolean.class).isEqualTo(true);
    }

    @Test
    void should_move_activities_to_the_record_a_spex_was_merged_into() {
        final UUID kept = fixtures.spex("1984", "Lasse-Maja", null);
        final UUID duplicate = fixtures.spex("1985", "Lasse Maja", null);
        final long activity = activity(spexare("Doris", null, true), duplicate);

        sync.applyAll(List.of(new FeedChange("100", "SPEX", duplicate, "MERGE", kept, null, null, null, null, null)));

        assertThat(jdbcClient.sql("SELECT spex_id FROM spex_activity WHERE activity_id = :a").param("a", activity).query(Long.class).single())
                .isEqualTo(key("spex", kept));
        assertThat(jdbcClient.sql("SELECT COUNT(*) FROM spex WHERE uuid = :u").param("u", duplicate.toString()).query(Long.class).single()).isZero();
    }

    @Test
    void should_link_actors_to_the_character_named_by_their_role() {
        final UUID original = fixtures.spex("1984", "Lasse-Maja", null);
        final UUID revival = fixtures.revival(original, "2013", "Lasse-Maja");
        final UUID ensemble = fixtures.taskCategory("Ensemble", true);
        final UUID actorTask = fixtures.task("Skådespelare", ensemble);
        final UUID character = fixtures.character(original, "Lasse-Maja", 1);
        final long inRevival = actor(activity(spexare("Erik", null, true), revival), actorTask, " lasse  MAJA ");
        final long unknown = actor(activity(spexare("Fia", null, true), original), actorTask, "Turisten");

        assertThat(actorCharacterService.linkByRole()).isEqualTo(1);
        assertThat(jdbcClient.sql("SELECT character_id FROM actor WHERE id = :a").param("a", inRevival).query(Long.class).single())
                .isEqualTo(key("spex_character", character));
        assertThat(jdbcClient.sql("SELECT character_id FROM actor WHERE id = :a").param("a", unknown).query(Long.class).optional()).isEmpty();
    }

    /**
     * The actors are written past Envers, which cannot audit a change to one it has no earlier revision of.
     */
    private void baselineRevisionOfActors() {
        jdbcClient.sql("INSERT INTO revinfo (modified_at, modified_by) VALUES (0, 'test')").update();
        jdbcClient.sql("""
                INSERT INTO actor_audit (id, uuid, role, vocal_id, task_activity_id, character_id, rev, revtype)
                SELECT id, uuid, role, vocal_id, task_activity_id, character_id, (SELECT MAX(id) FROM revinfo), 0 FROM actor""").update();
    }

    @Test
    void should_list_the_actors_that_could_not_be_linked_until_an_editor_picks_their_character() {
        final UUID original = fixtures.spex("1984", "Lasse-Maja", null);
        final UUID revival = fixtures.revival(original, "2013", "Lasse-Maja");
        final UUID actorTask = fixtures.task("Skådespelare", fixtures.taskCategory("Ensemble", true));
        final UUID character = fixtures.character(original, "Lasse-Maja", 1);

        fixtures.character(original, "Länsman", 2);
        fixtures.character(revival, "Lansman", 1);
        actor(activity(spexare("Erik", null, true), revival), actorTask, "Lasse-Maja");
        actor(activity(spexare("Fia", null, false), original), actorTask, "Turisten");
        actor(activity(spexare("Gun", null, true), original), actorTask, "");
        actor(activity(spexare("Hans", null, true), revival), actorTask, "Länsman");
        actorCharacterService.linkByRole();
        baselineRevisionOfActors();

        final var firstPage = graphQl(obtainEditorAccessToken()).document(UNLINKED).variable("first", 1).execute().errors().verify();

        firstPage.path("actorUnlinkedPaged.totalCount").entity(Integer.class).isEqualTo(2)
                .path("actorUnlinkedPaged.pageInfo.hasNextPage").entity(Boolean.class).isEqualTo(true)
                .path("actorUnlinkedPaged.edges[*].node.role").entityList(String.class).containsExactly("Turisten")
                .path("actorUnlinkedPaged.edges[0].node.spexare.firstName").entity(String.class).isEqualTo("Fia")
                .path("actorUnlinkedPaged.edges[0].node.spex.id").entity(String.class).isEqualTo(original.toString())
                .path("actorUnlinkedPaged.edges[0].node.spex.title").entity(String.class).isEqualTo("Lasse-Maja")
                .path("actorUnlinkedPaged.edges[0].node.task.name").entity(String.class).isEqualTo("Skådespelare");
        graphQl(obtainEditorAccessToken()).document(UNLINKED).variable("first", 1)
                .variable("after", firstPage.path("actorUnlinkedPaged.pageInfo.endCursor").entity(String.class).get())
                .execute().errors().verify()
                .path("actorUnlinkedPaged.pageInfo.hasNextPage").entity(Boolean.class).isEqualTo(false)
                .path("actorUnlinkedPaged.edges[*].node.role").entityList(String.class).containsExactly("Länsman");

        final Map<String, Object> actor = firstPage.path("actorUnlinkedPaged.edges[0].node")
                .entity(new ParameterizedTypeReference<Map<String, Object>>() {
                }).get();

        graphQl(obtainEditorAccessToken())
                .document("""
                        mutation($spexareId: ID!, $activityId: ID!, $taskActivityId: ID!, $id: ID!, $characterId: ID) {
                            actorUpdate(spexareId: $spexareId, activityId: $activityId, taskActivityId: $taskActivityId, vocalId: "UNKNOWN",
                                input: {id: $id}, characterId: $characterId) { role character { id } }
                        }""")
                .variable("spexareId", ((Map<?, ?>) actor.get("spexare")).get("id"))
                .variable("activityId", actor.get("activityId"))
                .variable("taskActivityId", actor.get("taskActivityId"))
                .variable("id", actor.get("id"))
                .variable("characterId", character)
                .execute().errors().verify()
                .path("actorUpdate.role").entity(String.class).isEqualTo("Turisten")
                .path("actorUpdate.character.id").entity(String.class).isEqualTo(character.toString());
        graphQl(obtainAdminAccessToken()).document(UNLINKED).variable("first", 10).variable("sort", List.of("taskActivity.activity.spexare.lastName"))
                .execute().errors().verify()
                .path("actorUnlinkedPaged.edges[*].node.role").entityList(String.class).containsExactly("Länsman");
    }

    @Test
    void should_give_the_list_of_unlinked_actors_to_editors_only() {
        for (final String token : List.of(obtainUserAccessToken(), spexipediaToken())) {
            graphQl(token).document(UNLINKED).variable("first", 10).execute()
                    .errors().satisfy(errors -> assertThat(errors)
                            .anyMatch(error -> "FORBIDDEN".equals(String.valueOf(error.getExtensions().get("classification")))));
        }
    }

    @Test
    void should_give_spexipedia_published_spexare_only_and_names_only_when_asked() {
        final UUID spex = fixtures.spex("1984", "Lasse-Maja", null);
        final UUID ensemble = fixtures.taskCategory("Ensemble", true);
        final UUID actorTask = fixtures.task("Skådespelare", ensemble);
        final UUID character = fixtures.character(spex, "Lasse-Maja", 1);

        actor(activity(spexare("Bertil", "Basen", true), spex), actorTask, "Lasse-Maja");
        activity(spexare("Greta", null, false), spex);
        actorCharacterService.linkByRole();

        final String token = spexipediaToken();
        final String query = """
                query($ids: [ID!]!, $names: Boolean!) {
                    spexipediaParticipants(spexIds: $ids, names: $names) { nickname name firstName lastName spexId taskIds characterIds }
                }""";

        graphQl(token).document(query).variable("ids", List.of(spex)).variable("names", false).execute().errors().verify()
                .path("spexipediaParticipants[*].nickname").entityList(String.class).containsExactly("Basen")
                .path("spexipediaParticipants[0].name").valueIsNull()
                .path("spexipediaParticipants[0].firstName").valueIsNull()
                .path("spexipediaParticipants[0].lastName").valueIsNull()
                .path("spexipediaParticipants[0].taskIds[0]").entity(String.class).isEqualTo(actorTask.toString())
                .path("spexipediaParticipants[0].characterIds[0]").entity(String.class).isEqualTo(character.toString());
        graphQl(token).document(query).variable("ids", List.of(spex)).variable("names", true).execute().errors().verify()
                .path("spexipediaParticipants[0].name").entity(String.class).isEqualTo("Bertil Testsson")
                .path("spexipediaParticipants[0].firstName").entity(String.class).isEqualTo("Bertil")
                .path("spexipediaParticipants[0].lastName").entity(String.class).isEqualTo("Testsson");
        final String spexareQuery = """
                query($ids: [ID!]!, $names: Boolean!) { spexipediaSpexare(ids: $ids, names: $names) { nickname name firstName lastName } }""";
        final List<String> ids = graphQl(token).document("{ spexipediaSpexareSearch(q: \"bertil\") { id firstName lastName } }").execute()
                .errors().verify()
                .path("spexipediaSpexareSearch[0].firstName").entity(String.class).isEqualTo("Bertil")
                .path("spexipediaSpexareSearch[0].lastName").entity(String.class).isEqualTo("Testsson")
                .path("spexipediaSpexareSearch[*].id").entityList(String.class).get();

        graphQl(token).document(spexareQuery).variable("ids", ids).variable("names", false).execute().errors().verify()
                .path("spexipediaSpexare[0].nickname").entity(String.class).isEqualTo("Basen")
                .path("spexipediaSpexare[0].firstName").valueIsNull()
                .path("spexipediaSpexare[0].lastName").valueIsNull();
        graphQl(token).document(spexareQuery).variable("ids", ids).variable("names", true).execute().errors().verify()
                .path("spexipediaSpexare[0].firstName").entity(String.class).isEqualTo("Bertil")
                .path("spexipediaSpexare[0].lastName").entity(String.class).isEqualTo("Testsson");
        graphQl(token).document("{ spexipediaSpexareSearch(q: \"greta\") { id } }").execute().errors().verify()
                .path("spexipediaSpexareSearch").entityList(Object.class).hasSize(0);
        graphQl(obtainAdminAccessToken()).document(query).variable("ids", List.of(spex)).variable("names", true).execute()
                .errors().satisfy(errors -> assertThat(errors).isNotEmpty());
    }

    @Test
    void should_give_media_only_the_spex_a_users_spexare_was_active_in() {
        final UUID original = fixtures.spex("1984", "Lasse-Maja", null);
        final UUID revival = fixtures.revival(original, "2013", "Lasse-Maja");
        final UUID other = fixtures.spex("1990", "Napoleon", null);
        final long hanna = spexare("Hanna", null, false);

        activity(hanna, revival);
        activity(hanna, revival);
        activity(spexare("Ivar", null, true), other);
        jdbcClient.sql("""
                        INSERT INTO user (uuid, external_id, spexare_id, created_by, created_at, version)
                        VALUES (UUID(), 'media-test-subject', :s, 'test', NOW(), 0)""")
                .param("s", hanna).update();

        final String query = "query($id: ID!) { mediaUserSpex(userId: $id) }";

        try {
            final String token = serviceToken("fgv-spexgram-service");

            graphQl(token).document(query).variable("id", "media-test-subject").execute().errors().verify()
                    .path("mediaUserSpex").entityList(String.class).containsExactly(revival.toString());
            graphQl(token).document(query).variable("id", "nobody").execute().errors().verify()
                    .path("mediaUserSpex").entityList(String.class).hasSize(0);
            graphQl(serviceToken("fgv-spexflix-service")).document(query).variable("id", "media-test-subject").execute().errors().verify()
                    .path("mediaUserSpex").entityList(String.class).containsExactly(revival.toString());
            graphQl(spexipediaToken()).document(query).variable("id", "media-test-subject").execute()
                    .errors().satisfy(errors -> assertThat(errors).isNotEmpty());
            graphQl(obtainAdminAccessToken()).document(query).variable("id", "media-test-subject").execute()
                    .errors().satisfy(errors -> assertThat(errors).isNotEmpty());
        } finally {
            jdbcClient.sql("DELETE FROM user WHERE external_id = 'media-test-subject'").update();
        }
    }

    @Test
    void should_give_spexflix_and_spexify_published_spexare_with_names_for_credits() {
        spexare("Kalle", "Kulan", true);
        spexare("Lisa", null, false);

        final String search = "query($q: String!) { mediaSpexareSearch(q: $q) { id nickname name firstName lastName } }";
        final String byIds = "query($ids: [ID!]!) { mediaSpexare(ids: $ids) { id nickname name } }";

        for (final String client : List.of("fgv-spexflix-service", "fgv-spexify-service")) {
            final String token = serviceToken(client);
            final List<String> ids = graphQl(token).document(search).variable("q", "kulan testsson").execute().errors().verify()
                    .path("mediaSpexareSearch[*].nickname").entityList(String.class).containsExactly("Kulan")
                    .path("mediaSpexareSearch[0].name").entity(String.class).isEqualTo("Kalle Testsson")
                    .path("mediaSpexareSearch[0].firstName").entity(String.class).isEqualTo("Kalle")
                    .path("mediaSpexareSearch[0].lastName").entity(String.class).isEqualTo("Testsson")
                    .path("mediaSpexareSearch[*].id").entityList(String.class).get();

            graphQl(token).document(search).variable("q", "lisa").execute().errors().verify()
                    .path("mediaSpexareSearch").entityList(Object.class).hasSize(0);
            graphQl(token).document(byIds).variable("ids", ids).execute().errors().verify()
                    .path("mediaSpexare[0].name").entity(String.class).isEqualTo("Kalle Testsson");
        }

        final String unpublished = jdbcClient.sql("SELECT uuid FROM spexare WHERE first_name = 'Lisa'").query(String.class).single();

        graphQl(serviceToken("fgv-spexify-service")).document(byIds).variable("ids", List.of(unpublished)).execute().errors().verify()
                .path("mediaSpexare").entityList(Object.class).hasSize(0);
        graphQl(spexipediaToken()).document(search).variable("q", "kulan").execute()
                .errors().satisfy(errors -> assertThat(errors).isNotEmpty());
    }

    /**
     * fgv-spexipedia-service's token, by client credentials; its secret is in the imported test realm.
     */
    private String spexipediaToken() {
        return serviceToken("fgv-spexipedia-service");
    }

    /**
     * A service account's token, by client credentials; its secret is in the imported test realm.
     */
    private String serviceToken(final String clientId) {
        final MultiValueMap<String, String> form = new LinkedMultiValueMap<>();

        form.add("grant_type", "client_credentials");
        form.add("client_id", clientId);
        form.add("client_secret", secret(clientId));

        @SuppressWarnings("unchecked") final Map<String, Object> response = WebClient.builder().build()
                .post()
                .uri(issuerUri + "/protocol/openid-connect/token")
                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .body(BodyInserters.fromFormData(form))
                .retrieve()
                .bodyToMono(Map.class)
                .block();

        return "Bearer " + response.get("access_token");
    }

    private String secret(final String clientId) {
        try {
            final JsonNode realm = objectMapper.readTree(new ClassPathResource("keycloak/fgv.json").getContentAsString(StandardCharsets.UTF_8));

            for (final JsonNode client : realm.get("clients")) {
                if (clientId.equals(client.get("clientId").asString())) {
                    return client.get("secret").asString();
                }
            }
            throw new IllegalStateException("No client " + clientId);
        } catch (final IOException e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    void aChangeThatKeepsFailingIsSkippedAndTheFeedGoesOn() {
        final String before = jdbcClient.sql("SELECT cursor_value FROM sync_source WHERE name = 'spexipedia'").query(String.class).optional().orElse(null);
        final UUID category = UUID.fromString("00000000-0000-7000-8000-0000000000e1");
        // A change without its record cannot be applied, however often it is tried
        final FeedChange broken = new FeedChange("9001", "SPEX", UUID.fromString("00000000-0000-7000-8000-0000000000e2"), "UPSERT", null,
                null, null, null, null, null);
        final FeedChange fine = new FeedChange("9002", "SPEX_CATEGORY", category, "UPSERT", null,
                new FeedChange.SpexCategory(category, "Efter den trasiga", "2026", null, false), null, null, null, null);
        final FeedChange.Page page = new FeedChange.Page(List.of(broken, fine), "9002", false);

        try {
            for (int attempt = 1; attempt < SyncService.MAX_ATTEMPTS; attempt++) {
                org.assertj.core.api.Assertions.assertThatThrownBy(() -> sync.applyPage(page, "9002")).isInstanceOf(RuntimeException.class);
                assertThat(jdbcClient.sql("SELECT COUNT(*) FROM spex_category WHERE uuid = :id").param("id", category.toString())
                        .query(Integer.class).single()).isZero();
            }
            sync.applyPage(page, "9002");

            assertThat(jdbcClient.sql("SELECT cursor_value FROM sync_source WHERE name = 'spexipedia'").query(String.class).single()).isEqualTo("9002");
            assertThat(jdbcClient.sql("SELECT name FROM spex_category WHERE uuid = :id").param("id", category.toString())
                    .query(String.class).single()).isEqualTo("Efter den trasiga");
            graphQl(obtainAdminAccessToken()).document("{ syncSources { skipped { sequence kind change id error } } }").execute()
                    .path("syncSources[0].skipped[0].sequence").entity(String.class).isEqualTo("9001")
                    .path("syncSources[0].skipped[0].kind").entity(String.class).isEqualTo("SPEX")
                    .path("syncSources[0].skipped[0].change").entity(String.class).isEqualTo("UPSERT");
        } finally {
            jdbcClient.sql("DELETE FROM sync_skipped").update();
            jdbcClient.sql("UPDATE sync_source SET cursor_value = :cursor, failing_sequence = NULL, failing_attempts = 0 WHERE name = 'spexipedia'")
                    .param("cursor", before).update();
        }
    }
}
