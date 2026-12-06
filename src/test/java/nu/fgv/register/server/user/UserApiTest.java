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

import nu.fgv.register.server.impex.JobService;
import nu.fgv.register.server.impex.model.ImpexType;
import nu.fgv.register.server.spexare.SpexareApi;
import nu.fgv.register.server.spexare.SpexareDto;
import nu.fgv.register.server.user.authority.AuthorityApi;
import nu.fgv.register.server.user.authority.AuthorityDto;
import nu.fgv.register.server.util.AbstractApiTest;
import org.junit.jupiter.api.Test;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpHeaders;
import org.springframework.restdocs.hypermedia.LinksSnippet;
import org.springframework.restdocs.payload.ResponseFieldsSnippet;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static nu.fgv.register.server.util.TestUuids.uuid;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.notNullValue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.when;
import static org.springframework.restdocs.hypermedia.HypermediaDocumentation.linkWithRel;
import static org.springframework.restdocs.mockmvc.MockMvcRestDocumentation.document;
import static org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.delete;
import static org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.get;
import static org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.put;
import static org.springframework.restdocs.operation.preprocess.Preprocessors.modifyHeaders;
import static org.springframework.restdocs.operation.preprocess.Preprocessors.preprocessRequest;
import static org.springframework.restdocs.operation.preprocess.Preprocessors.preprocessResponse;
import static org.springframework.restdocs.operation.preprocess.Preprocessors.prettyPrint;
import static org.springframework.restdocs.payload.PayloadDocumentation.fieldWithPath;
import static org.springframework.restdocs.payload.PayloadDocumentation.responseFields;
import static org.springframework.restdocs.payload.PayloadDocumentation.subsectionWithPath;
import static org.springframework.restdocs.request.RequestDocumentation.parameterWithName;
import static org.springframework.restdocs.request.RequestDocumentation.pathParameters;
import static org.springframework.restdocs.request.RequestDocumentation.queryParameters;
import static org.springframework.test.web.servlet.result.MockMvcResultHandlers.print;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * @author Anders Jacobsson
 * @since 2.0
 */
@WebMvcTest(value = UserApi.class)
class UserApiTest extends AbstractApiTest {

    private final ResponseFieldsSnippet responseFields = auditResponseFields.and(
            fieldWithPath("id").description("The id of the user"),
            fieldWithPath("externalId").description("The external id of the user"),
            fieldWithPath("email").description("The email of the user"),
            fieldWithPath("spexareAutoLink").description("Whether the user is linked to a spexare automatically by verified email address"),
            linksSubsection
    );
    private final LinksSnippet links = baseLinks.and(
            linkWithRel("users").description("Link to paged users").optional(),
            linkWithRel("authorities").description("Link to user authorities").optional(),
            linkWithRel("spexare").description("Link to user spexare").optional(),
            linkWithRel("revisions").description("Link to revisions").optional()
    );
    @MockitoBean
    private UserService service;
    @MockitoBean
    private AuthorityApi authorityApi;
    @MockitoBean
    private SpexareApi spexareApi;
    @MockitoBean
    private JobService jobService;

    @Test
    void should_get_paged() throws Exception {
        final var user1 = UserDto.builder().id(uuid(1)).email("email1@somewhere.com").build();
        final var user2 = UserDto.builder().id(uuid(2)).email("email2@somewhere.com").build();

        when(service.find(any(String.class), any(Pageable.class))).thenReturn(new PageImpl<>(List.of(user1, user2), PageRequest.of(1, 2, Sort.by("username")), 10));

        mockMvc
                .perform(
                        get("/api/users?page=1&size=2&sort=username,desc&filter=username:whatever")
                                .apiVersion("1.0")
                                .header(HttpHeaders.AUTHORIZATION, "Bearer token")
                                .header(HttpHeaders.ACCEPT_LANGUAGE, "en")
                )
                .andExpect(status().isOk())
                .andExpect(jsonPath("_embedded.users", hasSize(2)))
                .andDo(print())
                .andDo(
                        document(
                                "user-get-all-paged",
                                preprocessRequest(prettyPrint()),
                                preprocessResponse(prettyPrint(), modifyHeaders().removeMatching(HttpHeaders.CONTENT_LENGTH)),
                                pageLinks.and(
                                        subsectionWithPath("_embedded").description("The embedded section"),
                                        subsectionWithPath("_embedded.users[]").description("The elements"),
                                        fieldWithPath("_embedded.users[].id").description("The id of the user"),
                                        fieldWithPath("_embedded.users[].email").description("The email of the user"),
                                        fieldWithPath("_embedded.users[].createdBy").description("Who created the user"),
                                        fieldWithPath("_embedded.users[].createdAt").description("When was the user created"),
                                        fieldWithPath("_embedded.users[].lastModifiedBy").description("Who last modified the user"),
                                        fieldWithPath("_embedded.users[].lastModifiedAt").description("When was the user last modified"),
                                        subsectionWithPath("_embedded.users[]._links").description("The user links"),
                                        linksSubsection
                                ),
                                pagingLinks,
                                pagingQueryParameters.and(filterQueryParameterDescriptors),
                                secureRequestHeaders,
                                responseHeaders,
                                security(getRolesFromMethod(UserApi.class, "retrieve", Pageable.class, String.class))
                        )
                );
    }

    @Test
    void should_get_export() throws Exception {
        when(jobService.createExportJob(any(Class.class), anyList(), any(String.class), any(ImpexType.class), any(Locale.class))).thenReturn(1L);

        mockMvc
                .perform(
                        get("/api/users?ids=" + uuid(1) + "," + uuid(2) + "," + uuid(3) + "&type=excel")
                                .apiVersion("1.0")
                                .header(HttpHeaders.AUTHORIZATION, "Bearer token")
                                .header(HttpHeaders.ACCEPT_LANGUAGE, "en")
                )
                .andExpect(status().isAccepted())
                .andDo(print())
                .andDo(
                        document(
                                "user-get-export",
                                preprocessRequest(prettyPrint()),
                                preprocessResponse(prettyPrint()),
                                queryParameters(
                                        parameterWithName("type").description("The impex type (excel, excel_xls and pdf supported)"),
                                        parameterWithName("ids").description("The ids of the users to export").optional(),
                                        parameterWithName("filter").description("The filter to use for the users to export").optional()
                                ),
                                exportResponseFields,
                                security(getRolesFromMethod(UserApi.class, "retrieve", List.class, String.class, String.class, Locale.class))
                        )
                );
    }

    @Test
    void should_get() throws Exception {
        final var user = UserDto.builder().id(uuid(1)).email("email@somewhere.com").build();

        when(service.findById(any(UUID.class))).thenReturn(user);

        mockMvc
                .perform(
                        get("/api/users/{id}", uuid(1))
                                .apiVersion("1.0")
                                .header(HttpHeaders.AUTHORIZATION, "Bearer token")
                                .header(HttpHeaders.ACCEPT_LANGUAGE, "en")
                )
                .andExpect(status().isOk())
                .andExpect(jsonPath("id", is(notNullValue())))
                .andDo(print())
                .andDo(
                        document(
                                "user-get",
                                preprocessRequest(prettyPrint()),
                                preprocessResponse(prettyPrint(), modifyHeaders().removeMatching(HttpHeaders.CONTENT_LENGTH)),
                                pathParameters(
                                        parameterWithName("id").description("The id of the user")
                                ),
                                responseFields,
                                links,
                                secureRequestHeaders,
                                responseHeaders,
                                security(getRolesFromMethod(UserApi.class, "retrieve", UUID.class))
                        )
                );
    }

    @Test
    void should_retrieve_authorities() throws Exception {
        final var authority1 = AuthorityDto.builder().id("ROLE_USER").build();
        final var authority2 = AuthorityDto.builder().id("ROLE_EDITOR").build();
        when(service.getAuthoritiesByUser(any(UUID.class))).thenReturn(Set.of(authority1, authority2));

        mockMvc
                .perform(
                        get("/api/users/{userId}/authorities", uuid(1))
                                .apiVersion("1.0")
                                .header(HttpHeaders.AUTHORIZATION, "Bearer token")
                                .header(HttpHeaders.ACCEPT_LANGUAGE, "en")
                )
                .andExpect(status().isOk())
                .andExpect(jsonPath("_embedded.authorities", hasSize(2)))
                .andDo(print())
                .andDo(
                        document(
                                "user-authority-get",
                                preprocessRequest(prettyPrint()),
                                preprocessResponse(prettyPrint(), modifyHeaders().removeMatching(HttpHeaders.CONTENT_LENGTH)),
                                pathParameters(
                                        parameterWithName("userId").description("The id of the user")
                                ),
                                responseFields(
                                        subsectionWithPath("_embedded").description("The embedded section"),
                                        subsectionWithPath("_embedded.authorities[]").description("The elements"),
                                        fieldWithPath("_embedded.authorities[].id").description("The id of the authority"),
                                        fieldWithPath("_embedded.authorities[].label").description("The label of the authority"),
                                        fieldWithPath("_embedded.authorities[].createdBy").description("Who created the authority"),
                                        fieldWithPath("_embedded.authorities[].createdAt").description("When was the authority created"),
                                        fieldWithPath("_embedded.authorities[].lastModifiedBy").description("Who last modified the authority"),
                                        fieldWithPath("_embedded.authorities[].lastModifiedAt").description("When was the authority last modified"),
                                        linksSubsection
                                ),
                                secureRequestHeaders,
                                responseHeaders,
                                security(getRolesFromMethod(UserApi.class, "retrieveAuthorities", UUID.class))
                        )
                );
    }

    @Test
    void should_get_spexare() throws Exception {
        when(service.findSpexareByUser(any(UUID.class))).thenReturn(Optional.of(SpexareDto.builder().id(uuid(1)).build()));

        mockMvc
                .perform(
                        get("/api/users/{userId}/spexare", uuid(1))
                                .apiVersion("1.0")
                                .header(HttpHeaders.AUTHORIZATION, "Bearer token")
                                .header(HttpHeaders.ACCEPT_LANGUAGE, "en")
                )
                .andExpect(status().isOk())
                .andExpect(jsonPath("id", is(notNullValue())))
                .andDo(print())
                .andDo(
                        document(
                                "user-spexare-get",
                                preprocessRequest(prettyPrint()),
                                preprocessResponse(prettyPrint(), modifyHeaders().removeMatching(HttpHeaders.CONTENT_LENGTH)),
                                pathParameters(
                                        parameterWithName("userId").description("The id of the user")
                                ),
                                responseFields(
                                        fieldWithPath("id").description("The id of the spexare"),
                                        fieldWithPath("firstName").description("The first name of the spexare"),
                                        fieldWithPath("lastName").description("The last name of the spexare"),
                                        fieldWithPath("nickName").description("The nickname of the spexare"),
                                        fieldWithPath("image").description("The image of the spexare"),
                                        fieldWithPath("socialSecurityNumber").description("The social security number of the spexare"),
                                        fieldWithPath("deceased").description("The deceased status of the spexare"),
                                        fieldWithPath("published").description("The published status of the spexare"),
                                        fieldWithPath("graduation").description("The graduation of the spexare"),
                                        fieldWithPath("comment").description("The comment of the spexare"),
                                        fieldWithPath("createdBy").description("Who created the spexare"),
                                        fieldWithPath("createdAt").description("When was the spexare created"),
                                        fieldWithPath("lastModifiedBy").description("Who last modified the spexare"),
                                        fieldWithPath("lastModifiedAt").description("When was the spexare last modified")
                                ),
                                secureRequestHeaders,
                                responseHeaders,
                                security(getRolesFromMethod(UserApi.class, "retrieveSpexare", UUID.class))
                        )
                );
    }

    @Test
    void should_add_spexare() throws Exception {
        mockMvc
                .perform(
                        put("/api/users/{userId}/spexare/{id}", uuid(1), uuid(1))
                                .apiVersion("1.0")
                                .header(HttpHeaders.AUTHORIZATION, "Bearer token")
                                .header(HttpHeaders.ACCEPT_LANGUAGE, "en")
                )
                .andExpect(status().isNoContent())
                .andDo(print())
                .andDo(
                        document(
                                "user-spexare-add",
                                preprocessRequest(prettyPrint()),
                                preprocessResponse(prettyPrint(), modifyHeaders().removeMatching(HttpHeaders.CONTENT_LENGTH)),
                                pathParameters(
                                        parameterWithName("userId").description("The id of the user"),
                                        parameterWithName("id").description("The id of the spexare")
                                ),
                                secureRequestHeaders,
                                security(getRolesFromMethod(UserApi.class, "addSpexare", UUID.class, UUID.class))
                        )
                );
    }

    @Test
    void should_remove_spexare() throws Exception {
        mockMvc
                .perform(
                        delete("/api/users/{userId}/spexare", uuid(1))
                                .apiVersion("1.0")
                                .header(HttpHeaders.AUTHORIZATION, "Bearer token")
                                .header(HttpHeaders.ACCEPT_LANGUAGE, "en")
                )
                .andExpect(status().isNoContent())
                .andDo(print())
                .andDo(
                        document(
                                "user-spexare-remove",
                                preprocessRequest(prettyPrint()),
                                preprocessResponse(prettyPrint(), modifyHeaders().removeMatching(HttpHeaders.CONTENT_LENGTH)),
                                pathParameters(
                                        parameterWithName("userId").description("The id of the user")
                                ),
                                secureRequestHeaders,
                                security(getRolesFromMethod(UserApi.class, "removeSpexare", UUID.class))
                        )
                );
    }

}
