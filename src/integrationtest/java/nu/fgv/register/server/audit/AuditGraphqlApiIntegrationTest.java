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

import nu.fgv.register.server.spexare.Spexare;
import nu.fgv.register.server.spexare.SpexareRepository;
import nu.fgv.register.server.tag.Tag;
import nu.fgv.register.server.tag.TagRepository;
import nu.fgv.register.server.task.category.TaskCategory;
import nu.fgv.register.server.task.category.TaskCategoryRepository;
import nu.fgv.register.server.util.AbstractAuditable;
import nu.fgv.register.server.util.AbstractGraphqlIntegrationTest;
import nu.fgv.register.server.util.randomizer.RandomizerSupport;
import org.jeasy.random.EasyRandom;
import org.jeasy.random.EasyRandomParameters;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.keycloak.admin.client.Keycloak;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.graphql.execution.ErrorType;
import org.springframework.graphql.test.tester.GraphQlTester;
import org.springframework.graphql.test.tester.HttpGraphQlTester;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.jdbc.JdbcTestUtils;
import org.springframework.test.web.reactive.server.WebTestClient;
import tools.jackson.databind.ObjectMapper;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.function.UnaryOperator;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.jeasy.random.FieldPredicates.inClass;
import static org.jeasy.random.FieldPredicates.named;
import static org.jeasy.random.FieldPredicates.ofType;

/**
 * @author Anders Jacobsson
 * @since 2.0
 */
class AuditGraphqlApiIntegrationTest extends AbstractGraphqlIntegrationTest {

    private final EasyRandom random;
    private final SpexareRepository spexareRepository;
    private final TagRepository repository;
    private final TaskCategoryRepository taskCategoryRepository;

    @SuppressWarnings("SpringJavaInjectionPointsAutowiringInspection")
    @Autowired
    public AuditGraphqlApiIntegrationTest(final JdbcClient jdbcClient,
                                          final Keycloak keycloakAdminClient,
                                          final String keycloakClientId,
                                          final TagRepository repository,
                                          final SpexareRepository spexareRepository,
                                          final TaskCategoryRepository taskCategoryRepository,
                                          final ObjectMapper objectMapper) {
        super(jdbcClient, keycloakAdminClient, keycloakClientId, objectMapper);
        this.repository = repository;
        this.spexareRepository = spexareRepository;
        this.taskCategoryRepository = taskCategoryRepository;

        final EasyRandomParameters parameters = RandomizerSupport.parameters();

        parameters
                .excludeField(named("version").and(ofType(Long.class)).and(inClass(AbstractAuditable.class)));
        random = new EasyRandom(parameters);
    }

    @BeforeEach
    void setUp() {
        httpGraphQlTester = HttpGraphQlTester.create(
                WebTestClient.bindToServer()
                        .baseUrl("http://localhost:%s%s".formatted(localPort, graphqlPath))
                        .build()
        );

        JdbcTestUtils.deleteFromTables(jdbcClient, "tag", "tag_audit", "spexare", "spexare_audit", "task_category",
                "task_category_audit", "revchanges", "revinfo");
    }

    private Long firstRevisionOf(final Tag tag) {
        final List<Long> revisions = jdbcClient
                .sql("SELECT rev FROM tag_audit WHERE id = :id ORDER BY rev ASC")
                .param("id", tag.getId())
                .query(Long.class)
                .list();

        return revisions.getFirst();
    }

    /**
     * Envers stamps the time itself, so an old revision has to be made old afterwards.
     */
    private void backdateRevision(final Long revision, final LocalDate when) {
        jdbcClient
                .sql("UPDATE revinfo SET modified_at = :modifiedAt WHERE id = :id")
                .param("modifiedAt", when.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli())
                .param("id", revision)
                .update();
    }

    /**
     * An unpublished spexare, which a user may not read.
     */
    private Spexare persistUnpublishedSpexare() {
        final Spexare spexare = new Spexare();

        spexare.setFirstName("Olle");
        spexare.setLastName("Opublicerad");
        spexare.setDeceased(false);
        spexare.setPublished(false);

        return spexareRepository.save(spexare);
    }

    private Tag persistTag() {
        final Tag tag = random.nextObject(Tag.class);

        tag.setId(null);

        return repository.save(tag);
    }

    /**
     * Base data as the sync writes it, in a revision of its own made by the given author.
     */
    private void persistBaseDataBy(final String author) {
        final TaskCategory category = new TaskCategory();

        category.setName("Ensemble");
        category.setActorPresent(true);

        final TaskCategory saved = taskCategoryRepository.save(category);

        jdbcClient
                .sql("UPDATE revinfo SET modified_by = :author WHERE id = (SELECT rev FROM task_category_audit WHERE id = :id)")
                .param("author", author)
                .param("id", saved.getId())
                .update();
    }

    private GraphQlTester.Traversable feedAsAdmin(final UnaryOperator<GraphQlTester.Request<?>> narrow) {
        return narrow.apply(httpGraphQlTester
                        .mutate()
                        .headers(headers -> headers.set(HttpHeaders.AUTHORIZATION, obtainAdminAccessToken()))
                        .build()
                        .documentName("audit/revisionFeedPaged")
                        .variable("first", 10))
                .execute()
                .errors()
                .verify();
    }

    @Nested
    @DisplayName("Retrieve revisions")
    class RetrieveRevisionsTests {

        @Test
        void should_return_add_and_mod() {
            final var tag = persistTag();

            tag.setName("renamed");
            repository.save(tag);

            httpGraphQlTester
                    .mutate()
                    .headers(headers -> headers.set(HttpHeaders.AUTHORIZATION, obtainEditorAccessToken()))
                    .build()
                    .documentName("audit/revisions")
                    .variable("type", AuditedType.TAG)
                    .variable("id", tag.getUuid())
                    .execute()
                    .errors()
                    .verify()
                    .path("revisions").entityList(Object.class).hasSize(2)
                    .path("revisions[0].revisionType").entity(String.class).isEqualTo("MOD")
                    .path("revisions[0].changes[0].field").entity(String.class).isEqualTo("name")
                    .path("revisions[0].changes[0].newValue").entity(String.class).isEqualTo("renamed")
                    .path("revisions[1].revisionType").entity(String.class).isEqualTo("ADD");
        }

        @Test
        void should_return_FORBIDDEN_when_not_permitted() {
            final var spexare = persistUnpublishedSpexare();

            httpGraphQlTester
                    .mutate()
                    .headers(headers -> headers.set(HttpHeaders.AUTHORIZATION, obtainUserAccessToken()))
                    .build()
                    .documentName("audit/revisions")
                    .variable("type", AuditedType.SPEXARE)
                    .variable("id", spexare.getUuid())
                    .execute()
                    .errors()
                    .satisfy(errors -> assertThat(errors)
                            .anyMatch(error -> error.getExtensions().get("classification").toString().equals(ErrorType.FORBIDDEN.toString()))
                    );
        }
    }

    @Nested
    @DisplayName("Restore")
    class RestoreTests {

        @Test
        void should_restore_as_admin() {
            final var tag = persistTag();
            final var originalName = tag.getName();

            tag.setName("renamed");
            repository.save(tag);

            final Long firstRevision = firstRevisionOf(tag);

            httpGraphQlTester
                    .mutate()
                    .headers(headers -> headers.set(HttpHeaders.AUTHORIZATION, obtainAdminAccessToken()))
                    .build()
                    .documentName("audit/restore")
                    .variable("type", AuditedType.TAG)
                    .variable("id", tag.getUuid())
                    .variable("revision", firstRevision)
                    .variable("cascade", false)
                    .execute()
                    .errors()
                    .verify()
                    .path("restore.updated").entity(Integer.class).isEqualTo(1);

            assertThat(repository.findById(tag.getId()).orElseThrow().getName()).isEqualTo(originalName);
        }

        @Test
        void should_return_FORBIDDEN_when_editor() {
            final var tag = persistTag();

            httpGraphQlTester
                    .mutate()
                    .headers(headers -> headers.set(HttpHeaders.AUTHORIZATION, obtainEditorAccessToken()))
                    .build()
                    .documentName("audit/restore")
                    .variable("type", AuditedType.TAG)
                    .variable("id", tag.getUuid())
                    .variable("revision", 1L)
                    .variable("cascade", false)
                    .execute()
                    .errors()
                    .satisfy(errors -> assertThat(errors)
                            .anyMatch(error -> error.getExtensions().get("classification").toString().equals(ErrorType.FORBIDDEN.toString()))
                    );
        }
    }

    @Nested
    @DisplayName("Retrieve feed")
    class RetrieveFeedTests {

        @Test
        void should_return_entries_for_admin() {
            persistTag();

            httpGraphQlTester
                    .mutate()
                    .headers(headers -> headers.set(HttpHeaders.AUTHORIZATION, obtainAdminAccessToken()))
                    .build()
                    .documentName("audit/revisionFeedPaged")
                    .variable("first", 10)
                    .variable("type", AuditedType.TAG)
                    .execute()
                    .errors()
                    .verify()
                    .path("revisionFeedPaged.totalCount").entity(Integer.class).isEqualTo(1)
                    .path("revisionFeedPaged.edges[0].node.types").entityList(String.class).containsExactly("TAG");
        }

        @Test
        void should_filter_by_author() {
            persistTag();

            feedAsAdmin(tester -> tester.variable("modifiedBy", List.of("system")))
                    .path("revisionFeedPaged.totalCount").entity(Integer.class).isEqualTo(1);

            feedAsAdmin(tester -> tester.variable("modifiedBy", List.of("nobody@example.com")))
                    .path("revisionFeedPaged.totalCount").entity(Integer.class).isEqualTo(0);
        }

        @Test
        void should_filter_by_source() {
            persistTag();

            feedAsAdmin(tester -> tester.variable("sources", List.of(AuditSource.SYSTEM)))
                    .path("revisionFeedPaged.totalCount").entity(Integer.class).isEqualTo(1);

            feedAsAdmin(tester -> tester.variable("sources", List.of(AuditSource.IMPORT)))
                    .path("revisionFeedPaged.totalCount").entity(Integer.class).isEqualTo(0);
        }

        @Test
        void should_filter_by_date_range() {
            persistTag();

            feedAsAdmin(tester -> tester
                    .variable("from", LocalDate.now().toString())
                    .variable("to", LocalDate.now().toString()))
                    .path("revisionFeedPaged.totalCount").entity(Integer.class).isEqualTo(1);

            feedAsAdmin(tester -> tester.variable("to", LocalDate.now().minusDays(1).toString()))
                    .path("revisionFeedPaged.totalCount").entity(Integer.class).isEqualTo(0);
        }

        @Test
        void should_count_the_default_window_back_from_an_end_date_rather_than_from_today() {
            final var tag = persistTag();
            backdateRevision(firstRevisionOf(tag), LocalDate.now().minusDays(200));

            // Outside the 90 days before today, so the default window alone does not reach it.
            feedAsAdmin(tester -> tester)
                    .path("revisionFeedPaged.totalCount").entity(Integer.class).isEqualTo(0);

            // Naming an end date moves that window rather than leaving an empty intersection.
            feedAsAdmin(tester -> tester.variable("to", LocalDate.now().minusDays(195).toString()))
                    .path("revisionFeedPaged.totalCount").entity(Integer.class).isEqualTo(1);
        }

        @Test
        void should_leave_out_revisions_that_changed_only_base_data() {
            persistBaseDataBy("spexipedia");
            persistTag();

            feedAsAdmin(tester -> tester)
                    .path("revisionFeedPaged.totalCount").entity(Integer.class).isEqualTo(1)
                    .path("revisionFeedPaged.edges[0].node.types").entityList(String.class).containsExactly("TAG");
        }

        @Test
        void should_refuse_to_narrow_the_feed_to_base_data() {
            persistBaseDataBy("spexipedia");

            httpGraphQlTester
                    .mutate()
                    .headers(headers -> headers.set(HttpHeaders.AUTHORIZATION, obtainAdminAccessToken()))
                    .build()
                    .documentName("audit/revisionFeedPaged")
                    .variable("first", 10)
                    .variable("type", AuditedType.TASK_CATEGORY)
                    .execute()
                    .errors()
                    .satisfy(errors -> assertThat(errors)
                            .anyMatch(error -> error.getExtensions().get("classification").toString().equals(ErrorType.BAD_REQUEST.toString()))
                    );
        }

        @Test
        void should_return_FORBIDDEN_when_not_admin() {
            persistTag();

            httpGraphQlTester
                    .mutate()
                    .headers(headers -> headers.set(HttpHeaders.AUTHORIZATION, obtainEditorAccessToken()))
                    .build()
                    .documentName("audit/revisionFeedPaged")
                    .variable("first", 10)
                    .execute()
                    .errors()
                    .satisfy(errors -> assertThat(errors)
                            .anyMatch(error -> error.getExtensions().get("classification").toString().equals(ErrorType.FORBIDDEN.toString()))
                    );
        }
    }

    @Nested
    @DisplayName("Retrieve revision detail")
    class RetrieveDetailTests {

        @Test
        void should_return_what_changed_and_where_to_look_at_it() {
            final var tag = persistTag();
            final Long revision = firstRevisionOf(tag);

            httpGraphQlTester
                    .mutate()
                    .headers(headers -> headers.set(HttpHeaders.AUTHORIZATION, obtainAdminAccessToken()))
                    .build()
                    .documentName("audit/revisionDetail")
                    .variable("revision", revision)
                    .execute()
                    .errors()
                    .verify()
                    .path("revisionDetail.revision").entity(Long.class).isEqualTo(revision)
                    .path("revisionDetail.source").entity(String.class).isEqualTo("SYSTEM")
                    .path("revisionDetail.entities").entityList(Object.class).hasSize(1)
                    .path("revisionDetail.entities[0].type").entity(String.class).isEqualTo("TAG")
                    .path("revisionDetail.entities[0].entityId").entity(String.class).isEqualTo(tag.getUuid().toString())
                    .path("revisionDetail.entities[0].revisionType").entity(String.class).isEqualTo("ADD")
                    .path("revisionDetail.entities[0].changes[0].field").entity(String.class).isEqualTo("name")
                    .path("revisionDetail.entities[0].target.type").entity(String.class).isEqualTo("TAG")
                    .path("revisionDetail.entities[0].target.id").entity(String.class).isEqualTo(tag.getUuid().toString())
                    .path("revisionDetail.summary").entityList(Object.class).hasSize(1)
                    .path("revisionDetail.summary[0].count").entity(Long.class).isEqualTo(1L)
                    .path("revisionDetail.summary[0].returned").entity(Integer.class).isEqualTo(1);
        }

        @Test
        void should_cap_entities_per_type_but_count_them_all() {
            final List<Tag> tags = repository.saveAll(IntStream.range(0, 5)
                    .mapToObj(_ -> {
                        final Tag tag = random.nextObject(Tag.class);
                        tag.setId(null);
                        return tag;
                    })
                    .toList());
            final Long revision = firstRevisionOf(tags.getFirst());

            httpGraphQlTester
                    .mutate()
                    .headers(headers -> headers.set(HttpHeaders.AUTHORIZATION, obtainAdminAccessToken()))
                    .build()
                    .documentName("audit/revisionDetail")
                    .variable("revision", revision)
                    .variable("limitPerType", 2)
                    .execute()
                    .errors()
                    .verify()
                    .path("revisionDetail.entities").entityList(Object.class).hasSize(2)
                    .path("revisionDetail.summary[0].type").entity(String.class).isEqualTo("TAG")
                    .path("revisionDetail.summary[0].count").entity(Long.class).isEqualTo(5L)
                    .path("revisionDetail.summary[0].returned").entity(Integer.class).isEqualTo(2);
        }

        @Test
        void should_return_FORBIDDEN_when_not_admin() {
            final var tag = persistTag();

            httpGraphQlTester
                    .mutate()
                    .headers(headers -> headers.set(HttpHeaders.AUTHORIZATION, obtainEditorAccessToken()))
                    .build()
                    .documentName("audit/revisionDetail")
                    .variable("revision", firstRevisionOf(tag))
                    .execute()
                    .errors()
                    .satisfy(errors -> assertThat(errors)
                            .anyMatch(error -> error.getExtensions().get("classification").toString().equals(ErrorType.FORBIDDEN.toString()))
                    );
        }
    }

    @Nested
    @DisplayName("Retrieve authors")
    class RetrieveAuthorsTests {

        @Test
        void should_return_everyone_who_has_written_a_revision() {
            persistTag();

            httpGraphQlTester
                    .mutate()
                    .headers(headers -> headers.set(HttpHeaders.AUTHORIZATION, obtainAdminAccessToken()))
                    .build()
                    .documentName("audit/revisionAuthors")
                    .execute()
                    .errors()
                    .verify()
                    .path("revisionAuthors").entityList(String.class).contains("system");
        }

        @Test
        void should_leave_out_those_who_changed_only_base_data() {
            persistBaseDataBy("spexipedia");
            persistTag();

            httpGraphQlTester
                    .mutate()
                    .headers(headers -> headers.set(HttpHeaders.AUTHORIZATION, obtainAdminAccessToken()))
                    .build()
                    .documentName("audit/revisionAuthors")
                    .execute()
                    .errors()
                    .verify()
                    .path("revisionAuthors").entityList(String.class).contains("system").doesNotContain("spexipedia");
        }
    }

    @Nested
    @DisplayName("Revision origin")
    class RevisionOriginTests {

        @Test
        void should_record_a_restore_as_its_own_source() {
            final var tag = persistTag();

            tag.setName("renamed");
            repository.save(tag);

            httpGraphQlTester
                    .mutate()
                    .headers(headers -> headers.set(HttpHeaders.AUTHORIZATION, obtainAdminAccessToken()))
                    .build()
                    .documentName("audit/restore")
                    .variable("type", AuditedType.TAG)
                    .variable("id", tag.getUuid())
                    .variable("revision", firstRevisionOf(tag))
                    .variable("cascade", false)
                    .execute()
                    .errors()
                    .verify();

            feedAsAdmin(tester -> tester.variable("sources", List.of(AuditSource.RESTORE)))
                    .path("revisionFeedPaged.totalCount").entity(Integer.class).isEqualTo(1)
                    .path("revisionFeedPaged.edges[0].node.operation").entity(String.class).isEqualTo("restore")
                    .path("revisionFeedPaged.edges[0].node.comment").entity(String.class)
                    .matches(comment -> comment.startsWith("Restored from revision"));
        }

        @Test
        void should_record_the_graphql_operation_and_supplied_reason_behind_an_ordinary_edit() {
            final var tag = persistTag();

            httpGraphQlTester
                    .mutate()
                    .headers(headers -> {
                        headers.set(HttpHeaders.AUTHORIZATION, obtainAdminAccessToken());
                        headers.set("X-Audit-Reason", "Rättade stavfel");
                    })
                    .build()
                    .documentName("tag/tagUpdate")
                    .variable("id", tag.getUuid())
                    .variable("name", "renamed")
                    .execute()
                    .errors()
                    .verify();

            feedAsAdmin(tester -> tester.variable("sources", List.of(AuditSource.WEB)))
                    .path("revisionFeedPaged.totalCount").entity(Integer.class).isEqualTo(1)
                    .path("revisionFeedPaged.edges[0].node.operation").entity(String.class).isEqualTo("tagUpdate")
                    .path("revisionFeedPaged.edges[0].node.comment").entity(String.class).isEqualTo("Rättade stavfel");
        }
    }
}
