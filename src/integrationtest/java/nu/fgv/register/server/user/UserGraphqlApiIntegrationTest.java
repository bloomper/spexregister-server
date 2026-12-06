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

package nu.fgv.register.server.user;

import jakarta.ws.rs.core.Response;
import nu.fgv.register.server.spexare.Spexare;
import nu.fgv.register.server.spexare.SpexareRepository;
import nu.fgv.register.server.user.authority.Authority;
import nu.fgv.register.server.user.authority.AuthorityDto;
import nu.fgv.register.server.user.authority.AuthorityRepository;
import nu.fgv.register.server.util.AbstractAuditable;
import nu.fgv.register.server.util.AbstractGraphqlIntegrationTest;
import nu.fgv.register.server.util.randomizer.LabelsRandomizer;
import nu.fgv.register.server.util.randomizer.RandomizerSupport;
import nu.fgv.register.server.util.randomizer.SocialSecurityNumberRandomizer;
import org.jeasy.random.EasyRandom;
import org.jeasy.random.EasyRandomParameters;
import org.jeasy.random.randomizers.EmailRandomizer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.keycloak.admin.client.Keycloak;
import org.keycloak.admin.client.resource.UserResource;
import org.keycloak.representations.idm.CredentialRepresentation;
import org.keycloak.representations.idm.RoleRepresentation;
import org.keycloak.representations.idm.UserRepresentation;
import org.passay.data.CharacterData;
import org.passay.data.EnglishCharacterData;
import org.passay.generate.PasswordGenerator;
import org.passay.rule.AllowedCharacterRule;
import org.passay.rule.CharacterRule;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.graphql.execution.ErrorType;
import org.springframework.graphql.test.tester.HttpGraphQlTester;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.jdbc.JdbcTestUtils;
import org.springframework.test.web.reactive.server.WebTestClient;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.jeasy.random.FieldPredicates.inClass;
import static org.jeasy.random.FieldPredicates.named;
import static org.jeasy.random.FieldPredicates.ofType;

/**
 * @author Anders Jacobsson
 * @since 2.0
 */
class UserGraphqlApiIntegrationTest extends AbstractGraphqlIntegrationTest {

    private static final int PRE_CREATED_USERS_IN_KEYCLOAK = 3;

    private final EasyRandom random;
    private final UserRepository repository;
    private final AuthorityRepository authorityRepository;
    private final SpexareRepository spexareRepository;

    private final EmailRandomizer emailRandomizer = new EmailRandomizer();
    private final Random rnd = new SecureRandom();

    @SuppressWarnings("SpringJavaInjectionPointsAutowiringInspection")
    @Autowired
    public UserGraphqlApiIntegrationTest(final JdbcClient jdbcClient,
                                         final Keycloak keycloakAdminClient,
                                         final String keycloakClientId,
                                         final UserRepository repository,
                                         final AuthorityRepository authorityRepository,
                                         final SpexareRepository spexareRepository,
                                         final ObjectMapper objectMapper) {
        super(jdbcClient, keycloakAdminClient, keycloakClientId, objectMapper);
        this.repository = repository;
        this.authorityRepository = authorityRepository;
        this.spexareRepository = spexareRepository;

        final EasyRandomParameters parameters = RandomizerSupport.parameters();

        parameters
                .randomize(
                        named("labels"), new LabelsRandomizer()
                )
                .randomize(
                        named("email"), new EmailRandomizer()
                )
                .randomize(
                        named("socialSecurityNumber"), new SocialSecurityNumberRandomizer()
                )
                .excludeField(named("spexare").and(ofType(Spexare.class)).and(inClass(User.class)))
                .excludeField(named("partner").and(ofType(Spexare.class)).and(inClass(Spexare.class)))
                .excludeField(named("user").and(ofType(User.class)).and(inClass(Spexare.class)))
                .excludeField(named("activities").and(ofType(List.class)).and(inClass(Spexare.class)))
                .excludeField(named("tags").and(ofType(Set.class)).and(inClass(Spexare.class)))
                .excludeField(named("addresses").and(ofType(List.class)).and(inClass(Spexare.class)))
                .excludeField(named("memberships").and(ofType(List.class)).and(inClass(Spexare.class)))
                .excludeField(named("consents").and(ofType(List.class)).and(inClass(Spexare.class)))
                .excludeField(named("toggles").and(ofType(List.class)).and(inClass(Spexare.class)))
                .excludeField(named("tags").and(ofType(List.class)).and(inClass(Spexare.class)))
                .excludeField(named("version").and(ofType(Long.class)).and(inClass(AbstractAuditable.class)))
                .randomizationDepth(1);
        random = new EasyRandom(parameters);
    }

    @BeforeEach
    void setUp() {
        httpGraphQlTester = HttpGraphQlTester.create(
                WebTestClient.bindToServer()
                        .baseUrl("http://localhost:%s%s".formatted(localPort, graphqlPath))
                        .build()
        );

        JdbcTestUtils.deleteFromTables(jdbcClient, "user", "spexare", "user_audit", "spexare_audit");
    }

    @AfterEach
    void tearDown() {
    }

    private User randomizeUser() {
        return random.nextObject(User.class);
    }

    private User persistUser(final User user, final String... roles) {
        user.setId(null);
        final var representation = persistUserInKeycloak(roles);
        user.setExternalId(representation.getId());
        return repository.save(user);
    }

    private UserRepresentation persistUserInKeycloak(final String... roles) {
        final UserRepresentation userRepresentation = new UserRepresentation();

        userRepresentation.setEmail(emailRandomizer.getRandomValue());
        userRepresentation.setEnabled(false);

        final CredentialRepresentation credentialRepresentation = new CredentialRepresentation();

        credentialRepresentation.setType(CredentialRepresentation.PASSWORD);
        credentialRepresentation.setValue(generateTemporaryPassword());
        credentialRepresentation.setTemporary(true);

        try (final Response response = keycloakAdminClient
                .realm(keycloakRealm)
                .users()
                .create(userRepresentation)
        ) {
            if (response.getStatus() == HttpStatus.CREATED.value()) {
                final String locationPath = response.getLocation().getPath();
                final String id = locationPath.substring(locationPath.lastIndexOf('/') + 1);
                final UserResource userResource = keycloakAdminClient
                        .realm(keycloakRealm)
                        .users()
                        .get(id);

                if (roles.length != 0) {
                    final List<RoleRepresentation> roleRepresentations = getRoleRepresentationsInKeycloak().stream()
                            .filter(r -> List.of(roles).contains(r.getName()))
                            .toList();

                    userResource
                            .roles()
                            .clientLevel(keycloakClientId)
                            .add(roleRepresentations);
                }

                return userResource.toRepresentation();
            } else {
                throw new RuntimeException("Could not persist user in Keycloak");
            }
        }
    }

    private List<RoleRepresentation> getRoleRepresentationsInKeycloak() {
        return keycloakAdminClient
                .realm(keycloakRealm)
                .clients()
                .get(keycloakClientId)
                .roles()
                .list();
    }

    private List<RoleRepresentation> getRoleRepresentationsForUserInKeycloak(final User user) {
        return keycloakAdminClient
                .realm(keycloakRealm)
                .users()
                .get(user.getExternalId())
                .roles()
                .clientLevel(keycloakClientId)
                .listAll();
    }

    private UserRepresentation getUserRepresentationForUserInKeycloak(final User user) {
        return keycloakAdminClient
                .realm(keycloakRealm)
                .users()
                .get(user.getExternalId())
                .toRepresentation();
    }

    private Integer getUsersCountInKeycloak() {
        return keycloakAdminClient
                .realm(keycloakRealm)
                .users()
                .count();
    }

    private String generateTemporaryPassword() {
        final CharacterRule lowerCaseRule = new CharacterRule(EnglishCharacterData.LowerCase, 2);
        final CharacterRule upperCaseRule = new CharacterRule(EnglishCharacterData.UpperCase, 2);
        final CharacterRule digitRule = new CharacterRule(EnglishCharacterData.Digit, 2);
        final CharacterRule specialCharacterRule = new CharacterRule(new CharacterData() {
            public String getErrorCode() {
                return AllowedCharacterRule.ERROR_CODE;
            }

            public String getCharacters() {
                return "!@#$%^&*()_+";
            }
        }, 2);
        final PasswordGenerator passwordGenerator = new PasswordGenerator(15, List.of(specialCharacterRule, lowerCaseRule, upperCaseRule, digitRule));

        return passwordGenerator.generate().toString();
    }

    private String getRandomAuthority() {
        return AUTHORITIES.get(rnd.nextInt(AUTHORITIES.size()));
    }

    private List<String> getRandomAuthorities(final int numberOfAuthorities) {
        if (numberOfAuthorities > AUTHORITIES.size()) {
            throw new IllegalArgumentException();
        }
        final List<String> randomAuthorities = new ArrayList<>(AUTHORITIES);
        Collections.shuffle(randomAuthorities);
        return randomAuthorities.subList(0, numberOfAuthorities);
    }

    private Authority randomizeAuthority() {
        return random.nextObject(Authority.class);
    }

    private Authority persistAuthority(final Authority authority) {
        return authorityRepository.save(authority);
    }

    private Spexare randomizeSpexare() {
        return random.nextObject(Spexare.class);
    }

    private Spexare persistSpexare(final Spexare spexare) {
        spexare.setId(null);

        return spexareRepository.save(spexare);
    }

    @Nested
    @DisplayName("Retrieve paged")
    class RetrievePagedTests {

        @Test
        void should_return_zero() {
            httpGraphQlTester
                    .mutate()
                    .headers(headers -> headers.set(HttpHeaders.AUTHORIZATION, obtainAdminAccessToken()))
                    .build()
                    .documentName("user/userPaged")
                    .execute()
                    .errors()
                    .verify()
                    .path("userPaged.edges")
                    .entityList(UserDto.class)
                    .hasSize(0);
        }

        @Test
        void should_return_one() {
            final var user = persistUser(randomizeUser());

            httpGraphQlTester
                    .mutate()
                    .headers(headers -> headers.set(HttpHeaders.AUTHORIZATION, obtainAdminAccessToken()))
                    .build()
                    .documentName("user/userPaged")
                    .execute()
                    .errors()
                    .verify()
                    .path("userPaged.edges")
                    .entityList(UserDto.class)
                    .hasSize(1);
        }

        @Test
        void should_return_many() {
            final int size = 42;
            IntStream.range(0, size).forEach(i -> {
                final var user = persistUser(randomizeUser());
            });

            httpGraphQlTester
                    .mutate()
                    .headers(headers -> headers.set(HttpHeaders.AUTHORIZATION, obtainAdminAccessToken()))
                    .build()
                    .documentName("user/userPaged")
                    .variable("first", size)
                    .execute()
                    .errors()
                    .verify()
                    .path("userPaged.edges")
                    .entityList(UserDto.class)
                    .hasSize(size);
        }

        @Test
        void should_return_FORBIDDEN_when_not_permitted() {
            httpGraphQlTester
                    .mutate()
                    .headers(headers -> headers.set(HttpHeaders.AUTHORIZATION, obtainUserAccessToken()))
                    .build()
                    .documentName("user/userPaged")
                    .execute()
                    .errors()
                    .satisfy((errors) -> assertThat(errors)
                            .anyMatch(error -> error.getExtensions().get("classification").toString().equals(ErrorType.FORBIDDEN.toString()))
                    )
                    .path("userPaged")
                    .valueIsNull();

            assertThat(repository.count()).isZero();
        }
    }

    @Nested
    @DisplayName("Search")
    class SearchTests {

        @Test
        void should_find_by_email() {
            final var user = persistUser(randomizeUser());
            persistUser(randomizeUser());
            final String email = keycloakAdminClient.realm(keycloakRealm).users().get(user.getExternalId()).toRepresentation().getEmail();

            final List<UserDto> result = httpGraphQlTester
                    .mutate()
                    .headers(headers -> headers.set(HttpHeaders.AUTHORIZATION, obtainAdminAccessToken()))
                    .build()
                    .documentName("user/userSearch")
                    .variable("query", email)
                    .execute()
                    .errors()
                    .verify()
                    .path("userSearch")
                    .entityList(UserDto.class)
                    .get();

            assertThat(result).extracting(UserDto::getId).containsExactly(user.getUuid());
        }

        @Test
        void should_find_by_spexare_name() {
            final var spexare = randomizeSpexare();
            spexare.setFirstName("Zebulon");
            final var user = persistUser(randomizeUser());
            user.setSpexare(persistSpexare(spexare));
            repository.save(user);
            persistUser(randomizeUser());

            final List<UserDto> result = httpGraphQlTester
                    .mutate()
                    .headers(headers -> headers.set(HttpHeaders.AUTHORIZATION, obtainAdminAccessToken()))
                    .build()
                    .documentName("user/userSearch")
                    .variable("query", "Zebulon")
                    .execute()
                    .errors()
                    .verify()
                    .path("userSearch")
                    .entityList(UserDto.class)
                    .get();

            assertThat(result).extracting(UserDto::getId).containsExactly(user.getUuid());
        }

        @Test
        void should_return_the_first_users_when_blank() {
            IntStream.range(0, 3).forEach(_ -> persistUser(randomizeUser()));

            httpGraphQlTester
                    .mutate()
                    .headers(headers -> headers.set(HttpHeaders.AUTHORIZATION, obtainAdminAccessToken()))
                    .build()
                    .documentName("user/userSearch")
                    .variable("first", 2)
                    .execute()
                    .errors()
                    .verify()
                    .path("userSearch")
                    .entityList(UserDto.class)
                    .hasSize(2);
        }

        @Test
        void should_return_FORBIDDEN_when_not_permitted() {
            httpGraphQlTester
                    .mutate()
                    .headers(headers -> headers.set(HttpHeaders.AUTHORIZATION, obtainEditorAccessToken()))
                    .build()
                    .documentName("user/userSearch")
                    .variable("query", "anything")
                    .execute()
                    .errors()
                    .satisfy((errors) -> assertThat(errors)
                            .anyMatch(error -> error.getExtensions().get("classification").toString().equals(ErrorType.FORBIDDEN.toString()))
                    );
        }
    }

    @Nested
    @DisplayName("Retrieve paged backwards")
    class RetrievePagedBackwardsTests {

        @Test
        void should_return_last_page() {
            final var ids = persistPermittedUsers(25);

            httpGraphQlTester
                    .mutate()
                    .headers(headers -> headers.set(HttpHeaders.AUTHORIZATION, obtainAdminAccessToken()))
                    .build()
                    .documentName("user/userPagedCursor")
                    .variable("last", 10)
                    .execute()
                    .errors()
                    .verify()
                    .path("userPaged.totalCount").entity(Integer.class).isEqualTo(25)
                    .path("userPaged.pageInfo.hasNextPage").entity(Boolean.class).isEqualTo(false)
                    .path("userPaged.pageInfo.hasPreviousPage").entity(Boolean.class).isEqualTo(true)
                    .path("userPaged.edges[*].node.id").entityList(String.class).isEqualTo(asStrings(ids.subList(15, 25)));
        }

        @Test
        void should_return_everything_when_fewer_than_requested() {
            final var ids = persistPermittedUsers(5);

            httpGraphQlTester
                    .mutate()
                    .headers(headers -> headers.set(HttpHeaders.AUTHORIZATION, obtainAdminAccessToken()))
                    .build()
                    .documentName("user/userPagedCursor")
                    .variable("last", 10)
                    .execute()
                    .errors()
                    .verify()
                    .path("userPaged.totalCount").entity(Integer.class).isEqualTo(5)
                    .path("userPaged.pageInfo.hasNextPage").entity(Boolean.class).isEqualTo(false)
                    .path("userPaged.pageInfo.hasPreviousPage").entity(Boolean.class).isEqualTo(false)
                    .path("userPaged.edges[*].node.id").entityList(String.class).isEqualTo(asStrings(ids));
        }

        @Test
        void should_return_zero() {
            httpGraphQlTester
                    .mutate()
                    .headers(headers -> headers.set(HttpHeaders.AUTHORIZATION, obtainAdminAccessToken()))
                    .build()
                    .documentName("user/userPagedCursor")
                    .variable("last", 10)
                    .execute()
                    .errors()
                    .verify()
                    .path("userPaged.totalCount").entity(Integer.class).isEqualTo(0)
                    .path("userPaged.edges").entityList(UserDto.class).hasSize(0);
        }

        @Test
        void should_page_backwards_from_last_page() {
            final var ids = persistPermittedUsers(25);

            final String startCursor = httpGraphQlTester
                    .mutate()
                    .headers(headers -> headers.set(HttpHeaders.AUTHORIZATION, obtainAdminAccessToken()))
                    .build()
                    .documentName("user/userPagedCursor")
                    .variable("last", 10)
                    .execute()
                    .errors()
                    .verify()
                    .path("userPaged.pageInfo.startCursor")
                    .entity(String.class)
                    .get();

            httpGraphQlTester
                    .mutate()
                    .headers(headers -> headers.set(HttpHeaders.AUTHORIZATION, obtainAdminAccessToken()))
                    .build()
                    .documentName("user/userPagedCursor")
                    .variable("last", 10)
                    .variable("before", startCursor)
                    .execute()
                    .errors()
                    .verify()
                    .path("userPaged.pageInfo.hasNextPage").entity(Boolean.class).isEqualTo(true)
                    .path("userPaged.pageInfo.hasPreviousPage").entity(Boolean.class).isEqualTo(true)
                    .path("userPaged.edges[*].node.id").entityList(String.class).isEqualTo(asStrings(ids.subList(5, 15)));
        }

        @Test
        void should_round_trip_forwards_to_last_page() {
            final var ids = persistPermittedUsers(25);

            final String endCursor = httpGraphQlTester
                    .mutate()
                    .headers(headers -> headers.set(HttpHeaders.AUTHORIZATION, obtainAdminAccessToken()))
                    .build()
                    .documentName("user/userPagedCursor")
                    .variable("first", 15)
                    .execute()
                    .errors()
                    .verify()
                    .path("userPaged.pageInfo.endCursor")
                    .entity(String.class)
                    .get();

            httpGraphQlTester
                    .mutate()
                    .headers(headers -> headers.set(HttpHeaders.AUTHORIZATION, obtainAdminAccessToken()))
                    .build()
                    .documentName("user/userPagedCursor")
                    .variable("first", 10)
                    .variable("after", endCursor)
                    .execute()
                    .errors()
                    .verify()
                    .path("userPaged.pageInfo.hasNextPage").entity(Boolean.class).isEqualTo(false)
                    .path("userPaged.edges[*].node.id").entityList(String.class).isEqualTo(asStrings(ids.subList(15, 25)));
        }

        private List<String> asStrings(final List<UUID> ids) {
            return ids.stream().map(String::valueOf).toList();
        }

        private List<UUID> persistPermittedUsers(final int size) {

            return IntStream.range(0, size)
                    .mapToObj(_ -> {
                        final var user = persistUser(randomizeUser());
                        return user.getUuid();
                    })
                    .toList();
        }
    }

    @Nested
    @DisplayName("Retrieve paged with filtering")
    class RetrievePagedWithFilteringTests {

        @Test
        void should_return_zero() {
            final var user = persistUser(randomizeUser());

            httpGraphQlTester
                    .mutate()
                    .headers(headers -> headers.set(HttpHeaders.AUTHORIZATION, obtainAdminAccessToken()))
                    .build()
                    .documentName("user/userPaged")
                    .variable("filter", User_.EXTERNAL_ID + ":whatever")
                    .execute()
                    .errors()
                    .verify()
                    .path("userPaged.edges")
                    .entityList(UserDto.class)
                    .hasSize(0);
        }

        @Test
        void should_return_one() {
            final var user = persistUser(randomizeUser());

            httpGraphQlTester
                    .mutate()
                    .headers(headers -> headers.set(HttpHeaders.AUTHORIZATION, obtainAdminAccessToken()))
                    .build()
                    .documentName("user/userPaged")
                    .variable("filter", User_.ID + ":" + user.getUuid())
                    .execute()
                    .errors()
                    .verify()
                    .path("userPaged.edges")
                    .entityList(UserDto.class)
                    .hasSize(1);
        }

        @Test
        void should_return_many() {
            final int size = 42;
            final List<String> externalIds = new ArrayList<>();
            IntStream.range(0, size).forEach(i -> {
                final var user = persistUser(randomizeUser());
                externalIds.add(user.getExternalId());
            });

            httpGraphQlTester
                    .mutate()
                    .headers(headers -> headers.set(HttpHeaders.AUTHORIZATION, obtainAdminAccessToken()))
                    .build()
                    .documentName("user/userPaged")
                    .variable("filter", "( " + externalIds.stream().map(e -> "%s:%s".formatted(User_.EXTERNAL_ID, e)).collect(Collectors.joining(" OR ")) + " )")
                    .variable("first", size)
                    .execute()
                    .errors()
                    .verify()
                    .path("userPaged.edges")
                    .entityList(UserDto.class)
                    .hasSize(size);
        }

        @Test
        void should_return_FORBIDDEN_when_not_permitted() {
            httpGraphQlTester
                    .mutate()
                    .headers(headers -> headers.set(HttpHeaders.AUTHORIZATION, obtainUserAccessToken()))
                    .build()
                    .documentName("user/userPaged")
                    .variable("filter", User_.EXTERNAL_ID + ":whatever")
                    .execute()
                    .errors()
                    .satisfy((errors) -> assertThat(errors)
                            .anyMatch(error -> error.getExtensions().get("classification").toString().equals(ErrorType.FORBIDDEN.toString()))
                    )
                    .path("userPaged")
                    .valueIsNull();
        }
    }

    @Nested
    @DisplayName("Retrieve")
    class RetrieveTests {
        @Test
        void should_return_found() {
            final var user = persistUser(randomizeUser());

            httpGraphQlTester
                    .mutate()
                    .headers(headers -> headers.set(HttpHeaders.AUTHORIZATION, obtainAdminAccessToken()))
                    .build()
                    .documentName("user/user")
                    .variable("id", user.getUuid())
                    .execute()
                    .errors()
                    .verify()
                    .path("user", result -> result
                            .path("id").entity(UUID.class).isEqualTo(user.getUuid())
                    );
        }

        @Test
        void should_return_NOT_FOUND_when_not_found() {
            httpGraphQlTester
                    .mutate()
                    .headers(headers -> headers.set(HttpHeaders.AUTHORIZATION, obtainAdminAccessToken()))
                    .build()
                    .documentName("user/user")
                    .variable("id", UUID.randomUUID())
                    .execute()
                    .errors()
                    .satisfy((errors) -> assertThat(errors)
                            .anyMatch(error -> error.getExtensions().get("classification").toString().equals(ErrorType.NOT_FOUND.toString()))
                    )
                    .path("user")
                    .valueIsNull();
        }

        @Test
        void should_return_FORBIDDEN_when_not_permitted() {
            httpGraphQlTester
                    .mutate()
                    .headers(headers -> headers.set(HttpHeaders.AUTHORIZATION, obtainUserAccessToken()))
                    .build()
                    .documentName("user/user")
                    .variable("id", UUID.randomUUID())
                    .execute()
                    .errors()
                    .satisfy((errors) -> assertThat(errors)
                            .anyMatch(error -> error.getExtensions().get("classification").toString().equals(ErrorType.FORBIDDEN.toString()))
                    )
                    .path("user")
                    .valueIsNull();
        }
    }

    @Nested
    @DisplayName("Authorities")
    class AuthorityTests {

        @Test
        void should_return_zero() {
            final var user = persistUser(randomizeUser());

            httpGraphQlTester
                    .mutate()
                    .headers(headers -> headers.set(HttpHeaders.AUTHORIZATION, obtainAdminAccessToken()))
                    .build()
                    .documentName("user/user")
                    .variable("id", user.getUuid())
                    .execute()
                    .errors()
                    .verify()
                    .path("user.authorities")
                    .entityList(AuthorityDto.class)
                    .hasSize(0);

            assertThat(getUsersCountInKeycloak()).isEqualTo(1 + PRE_CREATED_USERS_IN_KEYCLOAK);
            assertThat(getRoleRepresentationsForUserInKeycloak(user)).isEmpty();
        }

        @Test
        void should_return_one() {
            final var authority = getRandomAuthority();
            final var user = persistUser(randomizeUser(), authority);

            httpGraphQlTester
                    .mutate()
                    .headers(headers -> headers.set(HttpHeaders.AUTHORIZATION, obtainAdminAccessToken()))
                    .build()
                    .documentName("user/user")
                    .variable("id", user.getUuid())
                    .execute()
                    .errors()
                    .verify()
                    .path("user.authorities")
                    .entityList(AuthorityDto.class)
                    .hasSize(1);

            assertThat(getUsersCountInKeycloak()).isEqualTo(1 + PRE_CREATED_USERS_IN_KEYCLOAK);
            final List<RoleRepresentation> assignedRoles = getRoleRepresentationsForUserInKeycloak(user);
            assertThat(assignedRoles).hasSize(1);
            assertThat(assignedRoles.getFirst().getName()).isEqualTo(authority);
        }

        @Test
        void should_return_many() {
            final var authorities = getRandomAuthorities(2);
            final var user = persistUser(randomizeUser(), authorities.getFirst(), authorities.get(1));

            httpGraphQlTester
                    .mutate()
                    .headers(headers -> headers.set(HttpHeaders.AUTHORIZATION, obtainAdminAccessToken()))
                    .build()
                    .documentName("user/user")
                    .variable("id", user.getUuid())
                    .execute()
                    .errors()
                    .verify()
                    .path("user.authorities")
                    .entityList(AuthorityDto.class)
                    .hasSize(2);

            assertThat(getUsersCountInKeycloak()).isEqualTo(1 + PRE_CREATED_USERS_IN_KEYCLOAK);
            final List<RoleRepresentation> assignedRoles = getRoleRepresentationsForUserInKeycloak(user);
            assertThat(assignedRoles).hasSize(2);
            assertThat(assignedRoles.stream().anyMatch(r -> authorities.getFirst().equals(r.getName()))).isTrue();
            assertThat(assignedRoles.stream().anyMatch(r -> authorities.get(1).equals(r.getName()))).isTrue();
        }

        @Test
        void should_return_FORBIDDEN_when_not_permitted_due_to_insufficient_role() {
            httpGraphQlTester
                    .mutate()
                    .headers(headers -> headers.set(HttpHeaders.AUTHORIZATION, obtainUserAccessToken()))
                    .build()
                    .documentName("user/user")
                    .variable("id", UUID.randomUUID())
                    .execute()
                    .errors()
                    .satisfy((errors) -> assertThat(errors)
                            .anyMatch(error -> error.getExtensions().get("classification").toString().equals(ErrorType.FORBIDDEN.toString()))
                    )
                    .path("user")
                    .valueIsNull();

            assertThat(repository.count()).isZero();
        }

    }

    @Nested
    @DisplayName("Spexare")
    class SpexareTests {

        private void addSpexare(final User user, final Spexare spexare) {

            httpGraphQlTester
                    .mutate()
                    .headers(headers -> headers.set(HttpHeaders.AUTHORIZATION, obtainAdminAccessToken()))
                    .build()
                    .documentName("user/userSpexareAdd")
                    .variable("userId", user.getUuid())
                    .variable("id", spexare.getUuid())
                    .execute()
                    .errors()
                    .verify()
                    .path("userSpexareAdd")
                    .valueIsNull();
        }

        @Test
        void should_set_missing_names_in_keycloak_when_adding() {
            final var user = persistUser(randomizeUser());
            final var spexare = persistSpexare(randomizeSpexare());

            addSpexare(user, spexare);

            final UserRepresentation representation = keycloakAdminClient.realm(keycloakRealm).users().get(user.getExternalId()).toRepresentation();
            assertThat(representation.getFirstName()).isEqualTo(spexare.getFirstName());
            assertThat(representation.getLastName()).isEqualTo(spexare.getLastName());
        }

        @Test
        void should_keep_existing_names_in_keycloak_when_adding() {
            final var user = persistUser(randomizeUser());
            final var spexare = persistSpexare(randomizeSpexare());
            final UserResource resource = keycloakAdminClient.realm(keycloakRealm).users().get(user.getExternalId());
            final UserRepresentation existing = resource.toRepresentation();
            existing.setFirstName("Given");
            existing.setLastName("Family");
            resource.update(existing);

            addSpexare(user, spexare);

            final UserRepresentation representation = resource.toRepresentation();
            assertThat(representation.getFirstName()).isEqualTo("Given");
            assertThat(representation.getLastName()).isEqualTo("Family");
        }

        @Test
        void should_return() {
            final var user = persistUser(randomizeUser());
            final var spexare = persistSpexare(randomizeSpexare());
            user.setSpexare(spexare);
            repository.save(user);

            httpGraphQlTester
                    .mutate()
                    .headers(headers -> headers.set(HttpHeaders.AUTHORIZATION, obtainAdminAccessToken()))
                    .build()
                    .documentName("user/user")
                    .variable("id", user.getUuid())
                    .execute()
                    .errors()
                    .verify()
                    .path("user.spexare", result -> result
                            .path("id").entity(UUID.class).isEqualTo(spexare.getUuid())
                    );
        }

        @Test
        void should_add() {
            final var user = persistUser(randomizeUser());
            final var spexare = persistSpexare(randomizeSpexare());

            httpGraphQlTester
                    .mutate()
                    .headers(headers -> headers.set(HttpHeaders.AUTHORIZATION, obtainAdminAccessToken()))
                    .build()
                    .documentName("user/user")
                    .variable("id", user.getUuid())
                    .execute()
                    .errors()
                    .verify()
                    .path("user.spexare")
                    .valueIsNull();

            httpGraphQlTester
                    .mutate()
                    .headers(headers -> headers.set(HttpHeaders.AUTHORIZATION, obtainAdminAccessToken()))
                    .build()
                    .documentName("user/userSpexareAdd")
                    .variable("userId", user.getUuid())
                    .variable("id", spexare.getUuid())
                    .execute()
                    .errors()
                    .verify()
                    .path("userSpexareAdd")
                    .valueIsNull();

            httpGraphQlTester
                    .mutate()
                    .headers(headers -> headers.set(HttpHeaders.AUTHORIZATION, obtainAdminAccessToken()))
                    .build()
                    .documentName("user/user")
                    .variable("id", user.getUuid())
                    .execute()
                    .errors()
                    .verify()
                    .path("user.spexare", result -> result
                            .path("id").entity(UUID.class).isEqualTo(spexare.getUuid())
                    );

            assertThat(repository.findById(user.getId()).map(User::getSpexare).orElseThrow(() -> new RuntimeException("User not found"))).isEqualTo(spexare);
        }

        @Test
        void should_return_NOT_FOUND_when_adding_and_user_not_found() {
            final var spexare = persistSpexare(randomizeSpexare());

            httpGraphQlTester
                    .mutate()
                    .headers(headers -> headers.set(HttpHeaders.AUTHORIZATION, obtainAdminAccessToken()))
                    .build()
                    .documentName("user/userSpexareAdd")
                    .variable("userId", UUID.randomUUID())
                    .variable("id", spexare.getUuid())
                    .execute()
                    .errors()
                    .satisfy((errors) -> assertThat(errors)
                            .anyMatch(error -> error.getExtensions().get("classification").toString().equals(ErrorType.NOT_FOUND.toString()))
                    )
                    .path("userSpexareAdd")
                    .valueIsNull();
        }

        @Test
        void should_return_NOT_FOUND_when_adding_and_spexare_not_found() {
            final var user = persistUser(randomizeUser());

            httpGraphQlTester
                    .mutate()
                    .headers(headers -> headers.set(HttpHeaders.AUTHORIZATION, obtainAdminAccessToken()))
                    .build()
                    .documentName("user/userSpexareAdd")
                    .variable("userId", user.getUuid())
                    .variable("id", UUID.randomUUID())
                    .execute()
                    .errors()
                    .satisfy((errors) -> assertThat(errors)
                            .anyMatch(error -> error.getExtensions().get("classification").toString().equals(ErrorType.NOT_FOUND.toString()))
                    )
                    .path("userSpexareAdd")
                    .valueIsNull();
        }

        @Test
        void should_remove() {
            final var user = persistUser(randomizeUser());
            final var spexare = persistSpexare(randomizeSpexare());
            user.setSpexare(spexare);
            repository.save(user);

            httpGraphQlTester
                    .mutate()
                    .headers(headers -> headers.set(HttpHeaders.AUTHORIZATION, obtainAdminAccessToken()))
                    .build()
                    .documentName("user/user")
                    .variable("id", user.getUuid())
                    .execute()
                    .errors()
                    .verify()
                    .path("user.spexare", result -> result
                            .path("id").entity(UUID.class).isEqualTo(spexare.getUuid())
                    );

            httpGraphQlTester
                    .mutate()
                    .headers(headers -> headers.set(HttpHeaders.AUTHORIZATION, obtainAdminAccessToken()))
                    .build()
                    .documentName("user/userSpexareRemove")
                    .variable("userId", user.getUuid())
                    .execute()
                    .errors()
                    .verify()
                    .path("userSpexareRemove")
                    .valueIsNull();

            httpGraphQlTester
                    .mutate()
                    .headers(headers -> headers.set(HttpHeaders.AUTHORIZATION, obtainAdminAccessToken()))
                    .build()
                    .documentName("user/user")
                    .variable("id", user.getUuid())
                    .execute()
                    .errors()
                    .verify()
                    .path("user.spexare")
                    .valueIsNull();

            assertThat(repository.findById(user.getId()).map(User::getSpexare)).isEmpty();
        }

        @Test
        void should_return_NOT_FOUND_when_removing_and_user_not_found() {
            httpGraphQlTester
                    .mutate()
                    .headers(headers -> headers.set(HttpHeaders.AUTHORIZATION, obtainAdminAccessToken()))
                    .build()
                    .documentName("user/userSpexareRemove")
                    .variable("userId", UUID.randomUUID())
                    .execute()
                    .errors()
                    .satisfy((errors) -> assertThat(errors)
                            .anyMatch(error -> error.getExtensions().get("classification").toString().equals(ErrorType.NOT_FOUND.toString()))
                    )
                    .path("userSpexareRemove")
                    .valueIsNull();
        }

        @Test
        void should_return_FORBIDDEN_when_adding_not_permitted_due_to_insufficient_permission() {
            final var user = persistUser(randomizeUser());
            final var spexare = persistSpexare(randomizeSpexare());

            httpGraphQlTester
                    .mutate()
                    .headers(headers -> headers.set(HttpHeaders.AUTHORIZATION, obtainUserAccessToken()))
                    .build()
                    .documentName("user/userSpexareAdd")
                    .variable("userId", user.getUuid())
                    .variable("id", spexare.getUuid())
                    .execute()
                    .errors()
                    .satisfy((errors) -> assertThat(errors)
                            .anyMatch(error -> error.getExtensions().get("classification").toString().equals(ErrorType.FORBIDDEN.toString()))
                    )
                    .path("userSpexareAdd")
                    .valueIsNull();
        }

        @Test
        void should_return_FORBIDDEN_when_adding_not_permitted_due_to_insufficient_role() {
            httpGraphQlTester
                    .mutate()
                    .headers(headers -> headers.set(HttpHeaders.AUTHORIZATION, obtainUserAccessToken()))
                    .build()
                    .documentName("user/userSpexareAdd")
                    .variable("userId", UUID.randomUUID())
                    .variable("id", UUID.randomUUID())
                    .execute()
                    .errors()
                    .satisfy((errors) -> assertThat(errors)
                            .anyMatch(error -> error.getExtensions().get("classification").toString().equals(ErrorType.FORBIDDEN.toString()))
                    )
                    .path("userSpexareAdd")
                    .valueIsNull();
        }

        @Test
        void should_return_FORBIDDEN_when_removing_not_permitted_due_to_insufficient_permission() {
            final var user = persistUser(randomizeUser());
            final var spexare = persistSpexare(randomizeSpexare());

            httpGraphQlTester
                    .mutate()
                    .headers(headers -> headers.set(HttpHeaders.AUTHORIZATION, obtainUserAccessToken()))
                    .build()
                    .documentName("user/userSpexareRemove")
                    .variable("userId", user.getUuid())
                    .execute()
                    .errors()
                    .satisfy((errors) -> assertThat(errors)
                            .anyMatch(error -> error.getExtensions().get("classification").toString().equals(ErrorType.FORBIDDEN.toString()))
                    )
                    .path("userSpexareRemove")
                    .valueIsNull();
        }

        @Test
        void should_return_FORBIDDEN_when_removing_not_permitted_due_to_insufficient_role() {
            httpGraphQlTester
                    .mutate()
                    .headers(headers -> headers.set(HttpHeaders.AUTHORIZATION, obtainUserAccessToken()))
                    .build()
                    .documentName("user/userSpexareRemove")
                    .variable("userId", UUID.randomUUID())
                    .execute()
                    .errors()
                    .satisfy((errors) -> assertThat(errors)
                            .anyMatch(error -> error.getExtensions().get("classification").toString().equals(ErrorType.FORBIDDEN.toString()))
                    )
                    .path("userSpexareRemove")
                    .valueIsNull();
        }
    }
}
