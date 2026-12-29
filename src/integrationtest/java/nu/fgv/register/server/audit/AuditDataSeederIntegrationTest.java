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

import nu.fgv.register.server.settings.Type;
import nu.fgv.register.server.settings.TypeRepository;
import nu.fgv.register.server.settings.TypeType;
import nu.fgv.register.server.spexare.Spexare;
import nu.fgv.register.server.spexare.SpexareRepository;
import nu.fgv.register.server.spexare.activity.Activity;
import nu.fgv.register.server.spexare.activity.ActivityRepository;
import nu.fgv.register.server.spexare.activity.task.TaskActivity;
import nu.fgv.register.server.spexare.activity.task.TaskActivityRepository;
import nu.fgv.register.server.spexare.address.Address;
import nu.fgv.register.server.spexare.address.AddressRepository;
import nu.fgv.register.server.tag.Tag;
import nu.fgv.register.server.tag.TagRepository;
import nu.fgv.register.server.task.Task;
import nu.fgv.register.server.task.TaskRepository;
import nu.fgv.register.server.task.category.TaskCategory;
import nu.fgv.register.server.task.category.TaskCategoryRepository;
import nu.fgv.register.server.user.User;
import nu.fgv.register.server.util.AbstractAuditable;
import nu.fgv.register.server.util.AbstractIntegrationTest;
import nu.fgv.register.server.util.data.AuditDataSeeder;
import nu.fgv.register.server.util.randomizer.CountryCodeRandomizer;
import nu.fgv.register.server.util.randomizer.LabelsRandomizer;
import nu.fgv.register.server.util.randomizer.RandomizerSupport;
import nu.fgv.register.server.util.randomizer.SocialSecurityNumberRandomizer;
import org.jeasy.random.EasyRandom;
import org.jeasy.random.EasyRandomParameters;
import org.jeasy.random.randomizers.EmailRandomizer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.keycloak.admin.client.Keycloak;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.jdbc.JdbcTestUtils;
import tools.jackson.databind.ObjectMapper;

import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import java.util.stream.IntStream;

import static nu.fgv.register.server.util.security.SecurityUtil.runAsSystem;
import static org.assertj.core.api.Assertions.assertThat;
import static org.jeasy.random.FieldPredicates.inClass;
import static org.jeasy.random.FieldPredicates.named;
import static org.jeasy.random.FieldPredicates.ofType;

/**
 * @author Anders Jacobsson
 * @since 2.0
 */
class AuditDataSeederIntegrationTest extends AbstractIntegrationTest {

    private static final List<String> EDITORS = List.of(
            "anna@fgv.nu",
            "erik@fgv.nu",
            "karin@fgv.nu",
            "lars@fgv.nu",
            "maria@fgv.nu",
            "olof@fgv.nu"
    );
    private final EasyRandom random;
    private final AuditDataSeeder seeder;
    private final TagRepository tagRepository;
    private final SpexareRepository spexareRepository;
    private final AddressRepository addressRepository;
    private final TypeRepository typeRepository;
    private final TaskCategoryRepository taskCategoryRepository;
    private final TaskRepository taskRepository;
    private final ActivityRepository activityRepository;
    private final TaskActivityRepository taskActivityRepository;
    private final AuditService auditService;

    @SuppressWarnings("SpringJavaInjectionPointsAutowiringInspection")
    @Autowired
    public AuditDataSeederIntegrationTest(final JdbcClient jdbcClient,
                                          final Keycloak keycloakAdminClient,
                                          final String keycloakClientId,
                                          final AuditDataSeeder seeder,
                                          final TagRepository tagRepository,
                                          final SpexareRepository spexareRepository,
                                          final AddressRepository addressRepository,
                                          final TypeRepository typeRepository,
                                          final TaskCategoryRepository taskCategoryRepository,
                                          final TaskRepository taskRepository,
                                          final ActivityRepository activityRepository,
                                          final TaskActivityRepository taskActivityRepository,
                                          final AuditService auditService,
                                          final ObjectMapper objectMapper) {
        super(jdbcClient, keycloakAdminClient, keycloakClientId, objectMapper);
        this.seeder = seeder;
        this.tagRepository = tagRepository;
        this.spexareRepository = spexareRepository;
        this.addressRepository = addressRepository;
        this.typeRepository = typeRepository;
        this.taskCategoryRepository = taskCategoryRepository;
        this.taskRepository = taskRepository;
        this.activityRepository = activityRepository;
        this.taskActivityRepository = taskActivityRepository;
        this.auditService = auditService;

        final EasyRandomParameters parameters = RandomizerSupport.parameters();

        parameters
                .randomize(named("labels"), new LabelsRandomizer())
                .randomize(named("emailAddress"), new EmailRandomizer())
                .randomize(named("country"), new CountryCodeRandomizer())
                .randomize(named("socialSecurityNumber"), new SocialSecurityNumberRandomizer())
                .excludeField(named("partner").and(ofType(Spexare.class)).and(inClass(Spexare.class)))
                .excludeField(named("user").and(ofType(User.class)).and(inClass(Spexare.class)))
                .excludeField(named("activities").and(ofType(List.class)).and(inClass(Spexare.class)))
                .excludeField(named("tags").and(ofType(Set.class)).and(inClass(Spexare.class)))
                .excludeField(named("addresses").and(ofType(List.class)).and(inClass(Spexare.class)))
                .excludeField(named("memberships").and(ofType(List.class)).and(inClass(Spexare.class)))
                .excludeField(named("consents").and(ofType(List.class)).and(inClass(Spexare.class)))
                .excludeField(named("toggles").and(ofType(List.class)).and(inClass(Spexare.class)))
                .excludeField(named("version").and(ofType(Long.class)).and(inClass(AbstractAuditable.class)))
                .randomizationDepth(1);
        random = new EasyRandom(parameters);
    }

    @BeforeEach
    void setUp() {
        JdbcTestUtils.deleteFromTables(jdbcClient, "address", "task_activity", "activity", "type", "spexare", "tag", "task",
                "task_category", "address_audit", "task_activity_audit", "activity_audit", "type_audit", "spexare_audit",
                "tag_audit", "task_audit", "task_category_audit", "revchanges", "revinfo");
    }

    private <T> T asAdmin(final Supplier<T> supplier) {
        final AtomicReference<T> result = new AtomicReference<>();

        runAsSystem(() -> result.set(supplier.get()));

        return result.get();
    }

    private Task persistTask(final String name) {
        final TaskCategory category = new TaskCategory();

        category.setName("Ensemble");
        category.setActorPresent(true);

        final Task task = new Task();

        task.setName(name);
        task.setCategory(taskCategoryRepository.save(category));

        return taskRepository.save(task);
    }

    private TaskActivity persistTaskActivity(final Task task) {
        final Activity activity = new Activity();

        activity.setSpexare(persistSpexare());

        final TaskActivity taskActivity = new TaskActivity();

        taskActivity.setActivity(activityRepository.save(activity));
        taskActivity.setTask(task);

        return taskActivityRepository.save(taskActivity);
    }

    private Tag persistTag() {
        final Tag tag = random.nextObject(Tag.class);

        tag.setId(null);

        return tagRepository.save(tag);
    }

    private Type persistType() {
        final var type = random.nextObject(Type.class);

        type.setType(TypeType.ADDRESS);

        return typeRepository.save(type);
    }

    private Spexare persistSpexare() {
        final var spexare = random.nextObject(Spexare.class);

        spexare.setId(null);

        return spexareRepository.save(spexare);
    }

    private Address persistAddress(final Type type, final Spexare spexare) {
        final var address = random.nextObject(Address.class);

        address.setId(null);
        address.setType(type);
        address.setSpexare(spexare);

        return addressRepository.save(address);
    }

    @Nested
    @DisplayName("Seed baseline")
    class SeedBaselineTests {

        @Test
        void should_give_every_row_a_single_creating_revision() {
            final var tag = persistTag();

            runAsSystem(() -> seeder.seedBaseline(jdbcClient));

            final List<RevisionDto> revisions = asAdmin(() -> auditService.findRevisions(AuditedType.TAG, tag.getUuid().toString()));

            assertThat(revisions).hasSize(1);
            assertThat(revisions.getFirst().revisionType().name()).isEqualTo("ADD");
            assertThat(revisions.getFirst().modifiedBy()).isEqualTo("system");
        }

        @Test
        void should_not_seed_any_further_history() {
            persistTag();

            runAsSystem(() -> seeder.seedBaseline(jdbcClient));

            final Integer revisions = jdbcClient.sql("SELECT COUNT(*) FROM revinfo").query(Integer.class).single();
            final Integer modifications = jdbcClient.sql("SELECT COUNT(*) FROM tag_audit WHERE revtype <> 0").query(Integer.class).single();

            assertThat(revisions).isEqualTo(1);
            assertThat(modifications).isZero();
        }
    }

    @Nested
    @DisplayName("Seed sample history")
    class SeedTests {

        @Test
        void should_produce_a_readable_multi_revision_history() {
            final var tag = persistTag();

            runAsSystem(() -> seeder.seedSampleHistory(jdbcClient, EDITORS));

            final List<RevisionDto> revisions = asAdmin(() -> auditService.findRevisions(AuditedType.TAG, tag.getUuid().toString()));

            assertThat(revisions).hasSizeGreaterThan(1);
            assertThat(revisions.getLast().revisionType().name()).isEqualTo("ADD");
            assertThat(revisions.getFirst().changes()).isNotEmpty();
            assertThat(revisions).extracting(RevisionDto::modifiedBy).doesNotContainNull();
            assertThat(revisions.getFirst().modifiedBy()).isIn(EDITORS);
        }

        @Test
        void should_spread_ordinary_edits_over_one_revision_each() {
            IntStream.range(0, 40).forEach(_ -> persistTag());

            runAsSystem(() -> seeder.seedSampleHistory(jdbcClient, EDITORS));

            final List<Integer> rowsPerRevision = jdbcClient
                    .sql("""
                            SELECT COUNT(*) FROM tag_audit a
                             JOIN revinfo r ON r.id = a.rev
                             WHERE a.revtype = 1 AND r.source <> 'IMPORT'
                             GROUP BY a.rev
                            """)
                    .query(Integer.class)
                    .list();

            assertThat(rowsPerRevision).as("the seeder must produce ordinary edits at all").isNotEmpty();
            assertThat(rowsPerRevision)
                    .as("an ordinary edit is one person changing one record, not a batch")
                    .containsOnly(1);
        }

        @Test
        void should_record_where_each_seeded_revision_came_from() {
            IntStream.range(0, 40).forEach(_ -> persistTag());

            runAsSystem(() -> seeder.seedSampleHistory(jdbcClient, EDITORS));

            final List<String> sources = jdbcClient
                    .sql("SELECT DISTINCT source FROM revinfo")
                    .query(String.class)
                    .list();
            final Integer withoutOrigin = jdbcClient
                    .sql("SELECT COUNT(*) FROM revinfo WHERE source IS NULL OR operation IS NULL")
                    .query(Integer.class)
                    .single();
            final Integer importsWithoutReason = jdbcClient
                    .sql("SELECT COUNT(*) FROM revinfo WHERE source = 'IMPORT' AND comment IS NULL")
                    .query(Integer.class)
                    .single();

            assertThat(withoutOrigin).as("every seeded revision must say where it came from").isZero();
            assertThat(importsWithoutReason).isZero();
            assertThat(sources).contains("SYSTEM", "WEB");
        }

        @Test
        void should_keep_revision_ids_in_the_same_order_as_their_timestamps() {
            IntStream.range(0, 40).forEach(_ -> persistTag());

            runAsSystem(() -> seeder.seedSampleHistory(jdbcClient, EDITORS));

            final Integer outOfOrder = jdbcClient
                    .sql("""
                            SELECT COUNT(*) FROM revinfo a
                             JOIN revinfo b ON b.id > a.id
                             WHERE b.modified_at < a.modified_at
                            """)
                    .query(Integer.class)
                    .single();

            assertThat(outOfOrder).isZero();
        }

        @Test
        void should_give_base_data_no_history_beyond_the_baseline() {
            IntStream.range(0, 40).forEach(i -> persistTask("Funktion " + i));

            runAsSystem(() -> seeder.seedSampleHistory(jdbcClient, EDITORS));

            final Integer seeded = jdbcClient.sql("SELECT COUNT(*) FROM task_audit").query(Integer.class).single();
            final Integer modifications = jdbcClient
                    .sql("SELECT COUNT(*) FROM task_audit WHERE revtype <> 0")
                    .query(Integer.class)
                    .single();

            assertThat(seeded).isEqualTo(40);
            assertThat(modifications).as("Spexipedia keeps the history of base data").isZero();
        }

        @Test
        void should_leave_the_live_data_untouched() {
            final var tag = persistTag();
            final var originalName = tag.getName();

            runAsSystem(() -> seeder.seedSampleHistory(jdbcClient, EDITORS));

            assertThat(tagRepository.findById(tag.getId()).orElseThrow().getName()).isEqualTo(originalName);
        }

        @Test
        void should_leave_exactly_one_open_row_per_entity() {
            final var type = persistType();

            IntStream.range(0, 30).forEach(_ -> {
                persistTag();
                final var spexare = persistSpexare();
                persistAddress(type, spexare);
                persistAddress(type, spexare);
            });

            runAsSystem(() -> seeder.seedSampleHistory(jdbcClient, EDITORS));

            List.of("tag_audit", "spexare_audit", "address_audit").forEach(table -> {
                final Integer withSeveralOpenRows = jdbcClient
                        .sql("SELECT COUNT(*) FROM (SELECT id FROM %s WHERE revend IS NULL GROUP BY id HAVING COUNT(*) > 1) duplicates".formatted(table))
                        .query(Integer.class)
                        .single();
                final Integer withoutOpenRow = jdbcClient
                        .sql("SELECT COUNT(*) FROM %s l WHERE NOT EXISTS (SELECT 1 FROM %s a WHERE a.id = l.id AND a.revend IS NULL)".formatted(table.replace("_audit", ""), table))
                        .query(Integer.class)
                        .single();
                final Integer danglingRevends = jdbcClient
                        .sql("""
                                SELECT COUNT(*) FROM %s a
                                 WHERE a.revend IS NOT NULL
                                   AND NOT EXISTS (SELECT 1 FROM %s n WHERE n.id = a.id AND n.rev = a.revend)
                                """.formatted(table, table))
                        .query(Integer.class)
                        .single();

                assertThat(withSeveralOpenRows).as("%s must have at most one open row per id", table).isZero();
                assertThat(withoutOpenRow).as("%s must have an open row for every live row", table).isZero();
                assertThat(danglingRevends).as("%s must not close a row at a revision it has no row for", table).isZero();
            });
        }

        @Test
        void should_seed_deleted_entities_that_are_absent_from_the_live_table() {
            final var type = persistType();
            final var spexare = persistSpexare();
            persistAddress(type, spexare);

            runAsSystem(() -> seeder.seedSampleHistory(jdbcClient, EDITORS));

            final List<String> deleted = jdbcClient
                    .sql("SELECT DISTINCT a.uuid FROM address_audit a WHERE a.revtype = 2 AND NOT EXISTS (SELECT 1 FROM address l WHERE l.id = a.id)")
                    .query(String.class)
                    .list();

            assertThat(deleted).isNotEmpty();

            final List<RevisionDto> revisions = asAdmin(() -> auditService.findRevisions(AuditedType.ADDRESS, deleted.getFirst()));

            assertThat(revisions).hasSize(2);
            assertThat(revisions.getFirst().revisionType().name()).isEqualTo("DEL");
            assertThat(revisions.getLast().revisionType().name()).isEqualTo("ADD");
        }

        @Test
        void should_not_reuse_deleted_identifiers_for_new_rows() {
            final var type = persistType();
            final var spexare = persistSpexare();
            persistAddress(type, spexare);

            runAsSystem(() -> seeder.seedSampleHistory(jdbcClient, EDITORS));

            final Long highestSeeded = jdbcClient
                    .sql("SELECT MAX(id) FROM address_audit")
                    .query(Long.class)
                    .single();

            final var fresh = persistAddress(type, spexare);

            assertThat(fresh.getId()).isGreaterThan(highestSeeded);
        }
    }

    @Nested
    @DisplayName("Association rendering against seeded history")
    class SeededAssociationTests {

        @Test
        void should_render_the_label_of_an_association_instead_of_its_id() {
            final var taskActivity = persistTaskActivity(persistTask("Scenmästare"));

            runAsSystem(() -> seeder.seedSampleHistory(jdbcClient, EDITORS));

            final List<RevisionDto> revisions = asAdmin(() -> auditService.findRevisions(AuditedType.TASK_ACTIVITY, taskActivity.getUuid().toString()));

            assertThat(revisions).isNotEmpty();
            assertThat(revisions)
                    .flatExtracting(RevisionDto::changes)
                    .filteredOn(change -> "task".equals(change.field()))
                    .isNotEmpty()
                    .allSatisfy(change -> assertThat(change.newValue())
                            .as("an association must render as its label, never as a bare identifier")
                            .isEqualTo("Scenmästare"));
        }
    }

    /**
     * The database may run in another time zone than the server, and its clock time need not exist in the server's: read
     * back as the server's, 02:30 on the night to summer time is refused by the driver.
     */
    @Test
    void should_end_each_revision_when_the_next_one_was_made_whatever_the_time_zone_of_the_database() {
        final var type = persistType();
        final var spexare = persistSpexare();

        persistTag();
        persistAddress(type, spexare);

        runAsSystem(() -> seeder.seedSampleHistory(jdbcClient, EDITORS));

        for (final String table : List.of("tag_audit", "spexare_audit", "address_audit")) {
            final List<Long> offsets = jdbcClient
                    .sql("SELECT a.revend_tstmp, r.modified_at FROM %s a JOIN revinfo r ON r.id = a.revend".formatted(table))
                    .query((rs, _) -> rs.getTimestamp(1).getTime() - rs.getLong(2))
                    .list();

            assertThat(offsets).as(table).isNotEmpty().containsOnly(0L);
        }
    }

    @Nested
    @DisplayName("Restore against seeded history")
    class RestoreTests {

        @Test
        void should_restore_a_tag_to_its_seeded_previous_value() {
            final var tag = persistTag();
            final var currentName = tag.getName();

            runAsSystem(() -> seeder.seedSampleHistory(jdbcClient, EDITORS));

            final List<RevisionDto> revisions = asAdmin(() -> auditService.findRevisions(AuditedType.TAG, tag.getUuid().toString()));
            final var oldest = revisions.getLast();

            asAdmin(() -> auditService.restore(AuditedType.TAG, tag.getUuid().toString(), oldest.revision(), false));

            final var restored = tagRepository.findById(tag.getId()).orElseThrow();

            assertThat(restored.getName()).isNotEqualTo(currentName);
            assertThat(restored.getCreatedBy()).isEqualTo(tag.getCreatedBy());
        }

        @Test
        void should_offer_to_recreate_a_seeded_deleted_address_when_cascading() {
            final var type = persistType();
            final var spexare = persistSpexare();
            persistAddress(type, spexare);

            runAsSystem(() -> seeder.seedSampleHistory(jdbcClient, EDITORS));

            final Long aliveAt = jdbcClient
                    .sql("""
                            SELECT a.rev FROM address_audit a
                             WHERE a.revtype = 0 AND a.spexare_id = ?
                               AND NOT EXISTS (SELECT 1 FROM address l WHERE l.id = a.id)
                             ORDER BY a.rev LIMIT 1
                            """)
                    .param(spexare.getId())
                    .query(Long.class)
                    .optional()
                    .orElse(null);

            assertThat(aliveAt).as("the seeder must produce a deleted address for the spexare").isNotNull();

            final var preview = asAdmin(() -> auditService.preview(AuditedType.SPEXARE, spexare.getUuid().toString(), aliveAt, true));

            assertThat(preview.entries())
                    .filteredOn(e -> e.action() == RestoreAction.CREATE)
                    .isNotEmpty();
        }
    }
}
