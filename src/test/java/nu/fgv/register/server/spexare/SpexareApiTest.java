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

package nu.fgv.register.server.spexare;

import nu.fgv.register.server.audit.AuditPurgeService;
import nu.fgv.register.server.impex.JobService;
import nu.fgv.register.server.impex.model.ImpexType;
import nu.fgv.register.server.util.AbstractApiTest;
import nu.fgv.register.server.util.search.Facet;
import nu.fgv.register.server.util.search.FacetGroup;
import nu.fgv.register.server.util.search.FacetValue;
import nu.fgv.register.server.util.search.PageWithFacets;
import nu.fgv.register.server.util.search.PageWithFacetsImpl;
import nu.fgv.register.server.util.search.PagedWithFacetsModel;
import nu.fgv.register.server.util.search.PagedWithFacetsResourcesAssembler;
import org.hibernate.search.engine.search.query.spi.SimpleSearchResultTotal;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.util.Pair;
import org.springframework.hateoas.EntityModel;
import org.springframework.hateoas.IanaLinkRelations;
import org.springframework.hateoas.Link;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.restdocs.hypermedia.LinksSnippet;
import org.springframework.restdocs.payload.ResponseFieldsSnippet;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

import static nu.fgv.register.server.util.TestUuids.uuid;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.notNullValue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.restdocs.headers.HeaderDocumentation.headerWithName;
import static org.springframework.restdocs.hypermedia.HypermediaDocumentation.linkWithRel;
import static org.springframework.restdocs.mockmvc.MockMvcRestDocumentation.document;
import static org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.delete;
import static org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.get;
import static org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.multipart;
import static org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.patch;
import static org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.post;
import static org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.put;
import static org.springframework.restdocs.operation.preprocess.Preprocessors.modifyHeaders;
import static org.springframework.restdocs.operation.preprocess.Preprocessors.preprocessRequest;
import static org.springframework.restdocs.operation.preprocess.Preprocessors.preprocessResponse;
import static org.springframework.restdocs.operation.preprocess.Preprocessors.prettyPrint;
import static org.springframework.restdocs.payload.PayloadDocumentation.fieldWithPath;
import static org.springframework.restdocs.payload.PayloadDocumentation.requestBody;
import static org.springframework.restdocs.payload.PayloadDocumentation.requestFields;
import static org.springframework.restdocs.payload.PayloadDocumentation.responseBody;
import static org.springframework.restdocs.payload.PayloadDocumentation.subsectionWithPath;
import static org.springframework.restdocs.request.RequestDocumentation.parameterWithName;
import static org.springframework.restdocs.request.RequestDocumentation.partWithName;
import static org.springframework.restdocs.request.RequestDocumentation.pathParameters;
import static org.springframework.restdocs.request.RequestDocumentation.queryParameters;
import static org.springframework.restdocs.request.RequestDocumentation.requestParts;
import static org.springframework.test.web.servlet.result.MockMvcResultHandlers.print;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * @author Anders Jacobsson
 * @since 2.0
 */
@WebMvcTest(value = SpexareApi.class)
class SpexareApiTest extends AbstractApiTest {

    private final ResponseFieldsSnippet responseFields = auditResponseFields.and(
            fieldWithPath("id").description("The id of the spexare"),
            fieldWithPath("firstName").description("The first name of the spexare"),
            fieldWithPath("lastName").description("The last name of the spexare"),
            fieldWithPath("nickName").description("The nickname of the spexare"),
            fieldWithPath("socialSecurityNumber").description("The social security number of the spexare"),
            fieldWithPath("deceased").description("The deceased status of the spexare"),
            fieldWithPath("published").description("The published status of the spexare"),
            fieldWithPath("graduation").description("The graduation of the spexare"),
            fieldWithPath("comment").description("The comment of the spexare"),
            fieldWithPath("image").description("The image of the spexare"),
            linksSubsection
    );
    private final LinksSnippet links = baseLinks.and(
            linkWithRel("image").description("Link to the current spexare's image").optional(),
            linkWithRel("activities").description("Link to the current spexare's activities").optional(),
            linkWithRel("memberships").description("Link to the current spexare's memberships").optional(),
            linkWithRel("consents").description("Link to the current spexare's consents").optional(),
            linkWithRel("toggles").description("Link to the current spexare's toggles").optional(),
            linkWithRel("addresses").description("Link to the current spexare's addresses").optional(),
            linkWithRel("tags").description("Link to the current spexare's tags").optional(),
            linkWithRel("partner").description("Link to the current spexare's partner").optional(),
            linkWithRel("revisions").description("Link to revisions").optional()
    );
    @MockitoBean
    private SpexareService service;
    @MockitoBean
    private SpexareImportService importService;
    @MockitoBean
    private JobService jobService;
    @MockitoBean
    private AuditPurgeService auditPurgeService;
    @MockitoBean
    private SpexareRemovalRequestService removalRequestService;
    @MockitoBean
    private PagedWithFacetsResourcesAssembler<SpexareDto> pagedWithFacetsResourcesAssembler; // must mock as it is not instantiated when using @WebMvcTest

    @Test
    void should_get_paged() throws Exception {
        final var spexare1 = SpexareDto.builder().id(uuid(1)).firstName("FirstName1").lastName("LastName1").build();
        final var spexare2 = SpexareDto.builder().id(uuid(2)).firstName("FirstName2").lastName("LastName2").build();

        when(service.find(any(String.class), any(Pageable.class))).thenReturn(new PageImpl<>(List.of(spexare1, spexare2), PageRequest.of(1, 2, Sort.by("firstName")), 10));

        mockMvc
                .perform(
                        get("/api/spexare?page=1&size=2&sort=firstName,desc&filter=firstName:whatever")
                                .apiVersion("1.0")
                                .header(HttpHeaders.AUTHORIZATION, "Bearer token")
                                .header(HttpHeaders.ACCEPT_LANGUAGE, "en")
                )
                .andExpect(status().isOk())
                .andExpect(jsonPath("_embedded.spexare", hasSize(2)))
                .andDo(print())
                .andDo(
                        document(
                                "spexare-get-all-paged",
                                preprocessRequest(prettyPrint()),
                                preprocessResponse(prettyPrint(), modifyHeaders().removeMatching(HttpHeaders.CONTENT_LENGTH)),
                                pageLinks.and(
                                        subsectionWithPath("_embedded").description("The embedded section"),
                                        subsectionWithPath("_embedded.spexare[]").description("The elements"),
                                        fieldWithPath("_embedded.spexare[].id").description("The id of the spexare"),
                                        fieldWithPath("_embedded.spexare[].firstName").description("The first name of the spexare"),
                                        fieldWithPath("_embedded.spexare[].lastName").description("The last name of the spexare"),
                                        fieldWithPath("_embedded.spexare[].nickName").description("The nickname of the spexare"),
                                        fieldWithPath("_embedded.spexare[].image").description("The image of the spexare"),
                                        fieldWithPath("_embedded.spexare[].createdBy").description("Who created the spexare"),
                                        fieldWithPath("_embedded.spexare[].createdAt").description("When was the spexare created"),
                                        fieldWithPath("_embedded.spexare[].lastModifiedBy").description("Who last modified the spexare"),
                                        fieldWithPath("_embedded.spexare[].lastModifiedAt").description("When was the spexare last modified"),
                                        subsectionWithPath("_embedded.spexare[]._links").description("The spexare links"),
                                        linksSubsection
                                ),
                                pagingLinks,
                                pagingQueryParameters.and(filterQueryParameterDescriptors),
                                secureRequestHeaders,
                                responseHeaders,
                                security(getRolesFromMethod(SpexareApi.class, "retrieve", Pageable.class, String.class))
                        )
                );
    }

    @Test
    void should_search_paged() throws Exception {
        final var spexare1 = SpexareDto.builder().id(uuid(1)).firstName("FirstName1").lastName("LastName1").build();
        final var spexare2 = SpexareDto.builder().id(uuid(2)).firstName("FirstName2").lastName("LastName2").build();
        final var facets = List.of(Facet.builder().id("facet").groups(List.of(FacetGroup.builder().id("group").values(List.of(FacetValue.builder().id("whatever").count(2L).build())).build())).build());
        final var pageWithFacets = new PageWithFacetsImpl<>(List.of(spexare1, spexare2), PageRequest.of(1, 2, Sort.by("firstName")), SimpleSearchResultTotal.of(2, true), facets);
        final var pageWithFacetsModel = PagedWithFacetsModel.of(
                pageWithFacets.stream().map(EntityModel::of).toList(),
                new PagedWithFacetsModel.PageMetadata(pageWithFacets.getSize(), pageWithFacets.getNumber(), pageWithFacets.getTotalElements(), pageWithFacets.getTotalPages()), pageWithFacets.getFacets()
        );
        pageWithFacetsModel.add(Link.of("https://whatever", IanaLinkRelations.FIRST));
        pageWithFacetsModel.add(Link.of("https://whatever", IanaLinkRelations.PREV));
        pageWithFacetsModel.add(Link.of("https://whatever", IanaLinkRelations.SELF));
        pageWithFacetsModel.add(Link.of("https://whatever", IanaLinkRelations.NEXT));
        pageWithFacetsModel.add(Link.of("https://whatever", IanaLinkRelations.LAST));

        when(service.search(any(String.class), anyList(), any(Pageable.class))).thenReturn(pageWithFacets);
        when(pagedWithFacetsResourcesAssembler.toModel(any(PageWithFacets.class))).thenReturn(pageWithFacetsModel);

        mockMvc
                .perform(
                        get("/api/spexare?q=FirstName&page=1&size=2&sort=firstName,desc")
                                .apiVersion("1.0")
                                .header(HttpHeaders.AUTHORIZATION, "Bearer token")
                                .header(HttpHeaders.ACCEPT_LANGUAGE, "en")
                )
                .andExpect(status().isOk())
                .andExpect(jsonPath("_embedded.spexare", hasSize(2)))
                .andDo(print())
                .andDo(
                        document(
                                "spexare-get-all-search",
                                preprocessRequest(prettyPrint()),
                                preprocessResponse(prettyPrint(), modifyHeaders().removeMatching(HttpHeaders.CONTENT_LENGTH)),
                                pageLinks.and(
                                        subsectionWithPath("_embedded").description("The embedded section"),
                                        subsectionWithPath("_embedded.spexare[]").description("The elements"),
                                        fieldWithPath("_embedded.spexare[].id").description("The id of the spexare"),
                                        fieldWithPath("_embedded.spexare[].firstName").description("The first name of the spexare"),
                                        fieldWithPath("_embedded.spexare[].lastName").description("The last name of the spexare"),
                                        fieldWithPath("_embedded.spexare[].nickName").description("The nickname of the spexare"),
                                        fieldWithPath("_embedded.spexare[].image").description("The image of the spexare"),
                                        fieldWithPath("_embedded.spexare[].createdBy").description("Who created the spexare"),
                                        fieldWithPath("_embedded.spexare[].createdAt").description("When was the spexare created"),
                                        fieldWithPath("_embedded.spexare[].lastModifiedBy").description("Who last modified the spexare"),
                                        fieldWithPath("_embedded.spexare[].lastModifiedAt").description("When was the spexare last modified"),
                                        subsectionWithPath("_embedded.spexare[]._links").description("The spexare links"),
                                        subsectionWithPath("facets").description("The facets"),
                                        linksSubsection
                                ),
                                pagingLinks,
                                pagingQueryParameters.and(
                                        parameterWithName("q").description("The query")
                                ),
                                secureRequestHeaders,
                                responseHeaders,
                                security(getRolesFromMethod(SpexareApi.class, "search", String.class, List.class, Pageable.class))
                        )
                );
    }

    @Test
    void should_get_export() throws Exception {
        when(jobService.createExportJob(any(), anyList(), any(String.class), any(ImpexType.class), isNull(), any(Locale.class))).thenReturn(1L);

        mockMvc
                .perform(
                        get("/api/spexare?ids=" + uuid(1) + "," + uuid(2) + "," + uuid(3) + "&type=pdf&reportType=pdf-address-labels")
                                .apiVersion("1.0")
                                .header(HttpHeaders.AUTHORIZATION, "Bearer token")
                                .header(HttpHeaders.ACCEPT_LANGUAGE, "en")
                )
                .andExpect(status().isAccepted())
                .andDo(print())
                .andDo(
                        document(
                                "spexare-get-export",
                                preprocessRequest(prettyPrint()),
                                preprocessResponse(prettyPrint()),
                                queryParameters(
                                        parameterWithName("type").description("The impex type (excel, excel_xls and pdf supported)"),
                                        parameterWithName("ids").description("The ids of the spexare to export").optional(),
                                        parameterWithName("filter").description("The filter to use for the spexare to export").optional(),
                                        parameterWithName("reportType").description("The report type (must be specified when type is pdf)").optional()
                                ),
                                exportResponseFields,
                                security(getRolesFromMethod(SpexareApi.class, "retrieve", List.class, String.class, String.class, String.class, Locale.class))
                        )
                );
    }

    @Test
    void should_get_export_me() throws Exception {
        when(service.findByCurrentUser()).thenReturn(Optional.of(SpexareDto.builder().id(uuid(1)).firstName("FirstName").lastName("LastName").build()));
        when(jobService.createExportJob(any(), anyList(), any(String.class), any(ImpexType.class), isNull(), any(Locale.class))).thenReturn(1L);

        mockMvc
                .perform(
                        get("/api/spexare/me?type=excel")
                                .apiVersion("1.0")
                                .header(HttpHeaders.AUTHORIZATION, "Bearer token")
                                .header(HttpHeaders.ACCEPT_LANGUAGE, "en")
                )
                .andExpect(status().isAccepted())
                .andDo(print())
                .andDo(
                        document(
                                "spexare-get-export-me",
                                preprocessRequest(prettyPrint()),
                                preprocessResponse(prettyPrint()),
                                queryParameters(
                                        parameterWithName("type").description("The impex type (excel and excel_xls supported)")
                                ),
                                exportResponseFields,
                                security(getRolesFromMethod(SpexareApi.class, "exportMe", String.class, Locale.class))
                        )
                );
    }

    @Test
    void should_request_removal() throws Exception {
        final var fields = new ConstrainedFields(SpexareRemovalRequestDto.class);
        final var dto = SpexareRemovalRequestDto.builder().reason("No longer interested").build();

        doNothing().when(removalRequestService).request(any(String.class));

        mockMvc
                .perform(
                        post("/api/spexare/me/removal-request")
                                .apiVersion("1.0")
                                .header(HttpHeaders.AUTHORIZATION, "Bearer token")
                                .header(HttpHeaders.ACCEPT_LANGUAGE, "en")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(dto))
                )
                .andExpect(status().isAccepted())
                .andDo(print())
                .andDo(
                        document(
                                "spexare-removal-request",
                                preprocessRequest(prettyPrint()),
                                preprocessResponse(prettyPrint()),
                                requestFields(
                                        fields.withPath("reason").description("Why the removal is requested (at most 2000 characters)").optional()
                                ),
                                secureRequestHeaders,
                                security(getRolesFromMethod(SpexareApi.class, "requestRemoval", SpexareRemovalRequestDto.class))
                        )
                );
    }

    @Test
    void should_create() throws Exception {
        final var fields = new ConstrainedFields(SpexareCreateDto.class);
        final var dto = SpexareCreateDto.builder().firstName("FirstName").lastName("LastName").deceased(false).published(true).build();

        when(service.create(any(SpexareCreateDto.class))).thenReturn(SpexareDto.builder().id(uuid(1)).firstName(dto.firstName()).lastName(dto.lastName()).build());

        mockMvc
                .perform(
                        post("/api/spexare")
                                .apiVersion("1.0")
                                .header(HttpHeaders.AUTHORIZATION, "Bearer token")
                                .header(HttpHeaders.ACCEPT_LANGUAGE, "en")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(dto))
                )
                .andExpect(status().isCreated())
                .andExpect(jsonPath("id", is(notNullValue())))
                .andDo(document(
                                "spexare-create",
                                preprocessRequest(prettyPrint(), modifyHeaders().removeMatching(HttpHeaders.CONTENT_LENGTH).removeMatching(HttpHeaders.HOST)),
                                preprocessResponse(prettyPrint(), modifyHeaders().removeMatching(HttpHeaders.CONTENT_LENGTH)),
                                requestFields(
                                        fields.withPath("firstName").description("The first name of the spexare"),
                                        fields.withPath("lastName").description("The last name of the spexare"),
                                        fields.withPath("nickName").description("The nickname of the spexare"),
                                        fields.withPath("socialSecurityNumber").description("The social security number of the spexare"),
                                        fields.withPath("deceased").description("The deceased status of the spexare"),
                                        fields.withPath("published").description("The published status of the spexare"),
                                        fields.withPath("graduation").description("The graduation of the spexare"),
                                        fields.withPath("comment").description("The comment of the spexare")
                                ),
                                responseFields,
                                links,
                                secureRequestHeaders,
                                createResponseHeaders,
                                security(getRolesFromMethod(SpexareApi.class, "create", SpexareCreateDto.class))
                        )
                );
    }

    @Test
    void should_create_import() throws Exception {
        when(jobService.createImportJob(any(), any(), any(ImpexType.class), any(Locale.class))).thenReturn(1L);

        mockMvc
                .perform(
                        post("/api/spexare?type=excel")
                                .apiVersion("1.0")
                                .header(HttpHeaders.AUTHORIZATION, "Bearer token")
                                .header(HttpHeaders.ACCEPT_LANGUAGE, "en")
                                .content(new byte[]{1, 2, 3})
                )
                .andExpect(status().isAccepted())
                .andDo(print())
                .andDo(
                        document(
                                "spexare-create-import",
                                preprocessRequest(prettyPrint()),
                                preprocessResponse(prettyPrint()),
                                queryParameters(
                                        parameterWithName("type").description("The impex type (excel, excel_xls and pdf supported)")
                                ),
                                importResponseFields,
                                security(getRolesFromMethod(SpexareApi.class, "createAndUpdate", byte[].class, String.class, Locale.class))
                        )
                );
    }

    @Test
    void should_get() throws Exception {
        final var spexare = SpexareDto.builder().id(uuid(1)).firstName("FirstName").lastName("LastName").build();

        when(service.findById(any(UUID.class))).thenReturn(spexare);

        mockMvc
                .perform(
                        get("/api/spexare/{id}", uuid(1))
                                .apiVersion("1.0")
                                .header(HttpHeaders.AUTHORIZATION, "Bearer token")
                                .header(HttpHeaders.ACCEPT_LANGUAGE, "en")
                )
                .andExpect(status().isOk())
                .andExpect(jsonPath("id", is(notNullValue())))
                .andDo(print())
                .andDo(
                        document(
                                "spexare-get",
                                preprocessRequest(prettyPrint()),
                                preprocessResponse(prettyPrint(), modifyHeaders().removeMatching(HttpHeaders.CONTENT_LENGTH)),
                                pathParameters(
                                        parameterWithName("id").description("The id of the spexare")
                                ),
                                responseFields,
                                links,
                                secureRequestHeaders,
                                responseHeaders,
                                security(getRolesFromMethod(SpexareApi.class, "retrieve", UUID.class))
                        )
                );
    }

    @Test
    void should_get_me() throws Exception {
        final var spexare = SpexareDto.builder().id(uuid(1)).firstName("FirstName").lastName("LastName").build();

        when(service.findByCurrentUser()).thenReturn(Optional.of(spexare));

        mockMvc
                .perform(
                        get("/api/spexare/me")
                                .apiVersion("1.0")
                                .header(HttpHeaders.AUTHORIZATION, "Bearer token")
                                .header(HttpHeaders.ACCEPT_LANGUAGE, "en")
                )
                .andExpect(status().isOk())
                .andExpect(jsonPath("id", is(notNullValue())))
                .andDo(print())
                .andDo(
                        document(
                                "spexare-get-me",
                                preprocessRequest(prettyPrint()),
                                preprocessResponse(prettyPrint(), modifyHeaders().removeMatching(HttpHeaders.CONTENT_LENGTH)),
                                responseFields,
                                links,
                                secureRequestHeaders,
                                responseHeaders,
                                security(getRolesFromMethod(SpexareApi.class, "retrieveMe"))
                        )
                );
    }

    @Test
    void should_update() throws Exception {
        final var fields = new ConstrainedFields(SpexareUpdateDto.class);
        final var spexare = SpexareDto.builder().id(uuid(1)).firstName("FirstName").lastName("LastName").build();
        final var dto = SpexareUpdateDto.builder().id(uuid(1)).firstName("FirstName").lastName("LastName").nickName("NickName").deceased(false).published(true).build();

        when(service.update(any(SpexareUpdateDto.class))).thenReturn(spexare);

        mockMvc
                .perform(
                        put("/api/spexare/{id}", uuid(1))
                                .apiVersion("1.0")
                                .header(HttpHeaders.AUTHORIZATION, "Bearer token")
                                .header(HttpHeaders.ACCEPT_LANGUAGE, "en")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(dto))
                )
                .andExpect(status().isOk())
                .andExpect(jsonPath("id", is(notNullValue())))
                .andDo(print())
                .andDo(
                        document(
                                "spexare-update",
                                preprocessRequest(prettyPrint()),
                                preprocessResponse(prettyPrint(), modifyHeaders().removeMatching(HttpHeaders.CONTENT_LENGTH)),
                                pathParameters(
                                        parameterWithName("id").description("The id of the spexare")
                                ),
                                requestFields(
                                        fields.withPath("id").description("The id of the spexare"),
                                        fields.withPath("firstName").description("The first name of the spexare"),
                                        fields.withPath("lastName").description("The last name of the spexare"),
                                        fields.withPath("nickName").description("The nickname of the spexare"),
                                        fields.withPath("socialSecurityNumber").description("The social security number of the spexare"),
                                        fields.withPath("deceased").description("The deceased status of the spexare"),
                                        fields.withPath("published").description("The published status of the spexare"),
                                        fields.withPath("graduation").description("The graduation of the spexare"),
                                        fields.withPath("comment").description("The comment of the spexare")
                                ),
                                responseFields,
                                links,
                                secureRequestHeaders,
                                responseHeaders,
                                security(getRolesFromMethod(SpexareApi.class, "update", UUID.class, SpexareUpdateDto.class))
                        )
                );
    }

    @Test
    void should_partial_update() throws Exception {
        final var fields = new ConstrainedFields(SpexareUpdateDto.class);
        final var spexare = SpexareDto.builder().id(uuid(1)).firstName("FirstName").lastName("LastName").build();
        final var dto = SpexareUpdateDto.builder().id(uuid(1)).firstName("FirstName").lastName("LastName").nickName("NickName").deceased(false).published(true).build();

        when(service.partialUpdate(any(SpexareUpdateDto.class))).thenReturn(spexare);

        mockMvc
                .perform(
                        patch("/api/spexare/{id}", uuid(1))
                                .apiVersion("1.0")
                                .header(HttpHeaders.AUTHORIZATION, "Bearer token")
                                .header(HttpHeaders.ACCEPT_LANGUAGE, "en")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(dto))
                )
                .andExpect(status().isOk())
                .andExpect(jsonPath("id", is(notNullValue())))
                .andDo(print())
                .andDo(
                        document(
                                "spexare-update-partial",
                                preprocessRequest(prettyPrint()),
                                preprocessResponse(prettyPrint(), modifyHeaders().removeMatching(HttpHeaders.CONTENT_LENGTH)),
                                pathParameters(
                                        parameterWithName("id").description("The id of the spexare")
                                ),
                                requestFields(
                                        fields.withPath("id").description("The id of the spexare"),
                                        fields.withPath("firstName").description("The first name of the spexare").optional(),
                                        fields.withPath("lastName").description("The last name of the spexare").optional(),
                                        fields.withPath("nickName").description("The nickname of the spexare").optional(),
                                        fields.withPath("socialSecurityNumber").description("The social security number of the spexare").optional(),
                                        fields.withPath("deceased").description("The deceased status of the spexare").optional(),
                                        fields.withPath("published").description("The published status of the spexare").optional(),
                                        fields.withPath("graduation").description("The graduation of the spexare").optional(),
                                        fields.withPath("comment").description("The comment of the spexare").optional()
                                ),
                                responseFields,
                                links,
                                secureRequestHeaders,
                                responseHeaders,
                                security(getRolesFromMethod(SpexareApi.class, "partialUpdate", UUID.class, SpexareUpdateDto.class))
                        )
                );
    }

    @Test
    @WithMockUser(roles = "fgv-spexregister_ADMIN")
    void should_delete() throws Exception {
        final var spexare = SpexareDto.builder().id(uuid(1)).firstName("FirstName").lastName("LastName").build();

        when(service.findById(any(UUID.class))).thenReturn(spexare);
        doNothing().when(service).deleteById(any(UUID.class));

        mockMvc
                .perform(
                        delete("/api/spexare/{id}", uuid(1))
                                .queryParam("purge", "true")
                                .apiVersion("1.0")
                                .header(HttpHeaders.AUTHORIZATION, "Bearer token")
                                .header(HttpHeaders.ACCEPT_LANGUAGE, "en")
                )
                .andExpect(status().isNoContent())
                .andDo(print())
                .andDo(
                        document(
                                "spexare-delete",
                                preprocessRequest(prettyPrint()),
                                preprocessResponse(prettyPrint(), modifyHeaders().removeMatching(HttpHeaders.CONTENT_LENGTH)),
                                pathParameters(
                                        parameterWithName("id").description("The id of the spexare")
                                ),
                                queryParameters(
                                        parameterWithName("purge").description("Whether to also remove the audit history of the spexare, leaving no trace of the person (default false)").optional()
                                ),
                                secureRequestHeaders,
                                security(getRolesFromMethod(SpexareApi.class, "delete", UUID.class, boolean.class))
                        )
                );
    }

    @Test
    @WithMockUser(roles = "fgv-spexregister_EDITOR")
    void should_not_delete_when_purging_without_admin() throws Exception {
        mockMvc
                .perform(
                        delete("/api/spexare/{id}", uuid(1))
                                .queryParam("purge", "true")
                                .apiVersion("1.0")
                                .header(HttpHeaders.AUTHORIZATION, "Bearer token")
                                .header(HttpHeaders.ACCEPT_LANGUAGE, "en")
                )
                .andExpect(status().isForbidden());

        verify(service, never()).deleteById(any(UUID.class));
        verify(auditPurgeService, never()).purgeSpexare(any(UUID.class));
    }

    @Test
    void should_download_image() throws Exception {
        final var image = Pair.of(new byte[]{10, 12}, MediaType.IMAGE_PNG_VALUE);

        when(service.getImage(any(UUID.class))).thenReturn(image);

        mockMvc
                .perform(
                        get("/api/spexare/{spexareId}/image", uuid(1))
                                .apiVersion("1.0")
                                .header(HttpHeaders.AUTHORIZATION, "Bearer token")
                                .header(HttpHeaders.ACCEPT_LANGUAGE, "en")
                )
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CONTENT_TYPE, image.getSecond()))
                .andExpect(header().longValue(HttpHeaders.CONTENT_LENGTH, image.getFirst().length))
                .andDo(print())
                .andDo(
                        document(
                                "spexare-image-get",
                                preprocessRequest(prettyPrint()),
                                preprocessResponse(prettyPrint()),
                                pathParameters(
                                        parameterWithName("spexareId").description("The id of the spexare")
                                ),
                                secureRequestHeaders,
                                responseHeaders.and(
                                        headerWithName(HttpHeaders.CONTENT_TYPE).description("The content type header"),
                                        headerWithName(HttpHeaders.CONTENT_LENGTH).description("The content length header")
                                ),
                                responseBody(),
                                security(getRolesFromMethod(SpexareApi.class, "downloadImage", UUID.class))
                        )
                );
    }

    @ParameterizedTest
    @ValueSource(strings = {"image/webp", "image/gif", "image/tiff", "image/heic", "image/heif"})
    void should_accept_webp_gif_tiff_and_heic_images(final String contentType) throws Exception {
        final var spexare = SpexareDto.builder().id(uuid(1)).firstName("FirstName").lastName("LastName").build();

        when(service.saveImage(any(UUID.class), any())).thenReturn(spexare);

        mockMvc
                .perform(
                        put("/api/spexare/{spexareId}/image", uuid(1))
                                .apiVersion("1.0")
                                .header(HttpHeaders.AUTHORIZATION, "Bearer token")
                                .contentType(MediaType.parseMediaType(contentType))
                                .content(new byte[]{10, 12})
                )
                .andExpect(status().isNoContent());
    }

    @Test
    void should_upload_image() throws Exception {
        final var image = new byte[]{10, 12};
        final var spexare = SpexareDto.builder().id(uuid(1)).firstName("FirstName").lastName("LastName").build();

        when(service.saveImage(any(UUID.class), any())).thenReturn(spexare);

        mockMvc
                .perform(
                        put("/api/spexare/{spexareId}/image", uuid(1))
                                .apiVersion("1.0")
                                .header(HttpHeaders.AUTHORIZATION, "Bearer token")
                                .header(HttpHeaders.ACCEPT_LANGUAGE, "en")
                                .contentType(MediaType.IMAGE_PNG)
                                .content(image)
                )
                .andExpect(status().isNoContent())
                .andDo(print())
                .andDo(
                        document(
                                "spexare-image-add",
                                preprocessRequest(prettyPrint()),
                                preprocessResponse(prettyPrint(), modifyHeaders().removeMatching(HttpHeaders.CONTENT_LENGTH)),
                                pathParameters(
                                        parameterWithName("spexareId").description("The id of the spexare")
                                ),
                                secureRequestHeaders.and(
                                        headerWithName(HttpHeaders.CONTENT_TYPE).description("The content type (image/png, image/jpeg, image/webp, image/gif, image/tiff, image/heic, image/heif and image/svg+xml supported; TIFF is stored as PNG and HEIC/HEIF as JPEG, and an SVG with scripts or external references is refused)")
                                ),
                                requestBody(),
                                security(getRolesFromMethod(SpexareApi.class, "uploadImage", UUID.class, byte[].class))
                        )
                );
    }

    @Test
    void should_upload_image_via_multipart() throws Exception {
        final var image = new MockMultipartFile("file", "image.png", MediaType.IMAGE_PNG_VALUE, new byte[]{10, 12});
        final var spexare = SpexareDto.builder().id(uuid(1)).firstName("FirstName").lastName("LastName").build();

        when(service.saveImage(any(UUID.class), any())).thenReturn(spexare);

        mockMvc
                .perform(
                        multipart("/api/spexare/{spexareId}/image", uuid(1))
                                .file(image)
                                .apiVersion("1.0")
                                .header(HttpHeaders.AUTHORIZATION, "Bearer token")
                                .header(HttpHeaders.ACCEPT_LANGUAGE, "en")
                )
                .andExpect(status().isNoContent())
                .andDo(print())
                .andDo(
                        document(
                                "spexare-image-add-multipart",
                                preprocessRequest(prettyPrint()),
                                preprocessResponse(prettyPrint(), modifyHeaders().removeMatching(HttpHeaders.CONTENT_LENGTH)),
                                pathParameters(
                                        parameterWithName("spexareId").description("The id of the spexare")
                                ),
                                secureRequestHeaders,
                                requestParts(
                                        partWithName("file").description("The image to upload")
                                ),
                                security(getRolesFromMethod(SpexareApi.class, "uploadImage", UUID.class, MultipartFile.class))
                        )
                );
    }

    @Test
    void should_delete_image() throws Exception {
        final var spexare = SpexareDto.builder().id(uuid(1)).firstName("FirstName").lastName("LastName").build();

        when(service.deleteImage(any(UUID.class))).thenReturn(spexare);

        mockMvc
                .perform(
                        delete("/api/spexare/{spexareId}/image", uuid(1))
                                .apiVersion("1.0")
                                .header(HttpHeaders.AUTHORIZATION, "Bearer token")
                                .header(HttpHeaders.ACCEPT_LANGUAGE, "en")
                )
                .andExpect(status().isNoContent())
                .andDo(print())
                .andDo(
                        document(
                                "spexare-image-remove",
                                preprocessRequest(prettyPrint()),
                                preprocessResponse(prettyPrint(), modifyHeaders().removeMatching(HttpHeaders.CONTENT_LENGTH)),
                                pathParameters(
                                        parameterWithName("spexareId").description("The id of the spexare")
                                ),
                                secureRequestHeaders,
                                security(getRolesFromMethod(SpexareApi.class, "deleteImage", UUID.class))
                        )
                );
    }

    @Test
    void should_get_partner() throws Exception {
        final var partner = SpexareDto.builder().id(uuid(1)).firstName("FirstName").lastName("LastName").build();

        when(service.findPartnerBySpexare(any(UUID.class))).thenReturn(Optional.of(partner));

        mockMvc
                .perform(
                        get("/api/spexare/{spexareId}/partner", uuid(1))
                                .apiVersion("1.0")
                                .header(HttpHeaders.AUTHORIZATION, "Bearer token")
                                .header(HttpHeaders.ACCEPT_LANGUAGE, "en")
                )
                .andExpect(status().isOk())
                .andExpect(jsonPath("id", is(notNullValue())))
                .andDo(print())
                .andDo(
                        document(
                                "spexare-partner-get",
                                preprocessRequest(prettyPrint()),
                                preprocessResponse(prettyPrint(), modifyHeaders().removeMatching(HttpHeaders.CONTENT_LENGTH)),
                                pathParameters(
                                        parameterWithName("spexareId").description("The id of the spexare")
                                ),
                                responseFields,
                                links,
                                secureRequestHeaders,
                                responseHeaders,
                                security(getRolesFromMethod(SpexareApi.class, "retrievePartner", UUID.class))
                        )
                );
    }

    @Test
    void should_add_partner() throws Exception {
        mockMvc
                .perform(
                        put("/api/spexare/{spexareId}/partner/{id}", uuid(1), uuid(1))
                                .apiVersion("1.0")
                                .header(HttpHeaders.AUTHORIZATION, "Bearer token")
                                .header(HttpHeaders.ACCEPT_LANGUAGE, "en")
                )
                .andExpect(status().isNoContent())
                .andDo(document(
                                "spexare-partner-add",
                                preprocessRequest(prettyPrint(), modifyHeaders().removeMatching(HttpHeaders.CONTENT_LENGTH).removeMatching(HttpHeaders.HOST)),
                                preprocessResponse(prettyPrint(), modifyHeaders().removeMatching(HttpHeaders.CONTENT_LENGTH)),
                                pathParameters(
                                        parameterWithName("spexareId").description("The id of the spexare"),
                                        parameterWithName("id").description("The id of the partner")
                                ),
                                secureRequestHeaders,
                                security(getRolesFromMethod(SpexareApi.class, "addPartner", UUID.class, UUID.class))
                        )
                );
    }

    @Test
    void should_remove_partner() throws Exception {
        mockMvc
                .perform(
                        delete("/api/spexare/{spexareId}/partner", uuid(1))
                                .apiVersion("1.0")
                                .header(HttpHeaders.AUTHORIZATION, "Bearer token")
                                .header(HttpHeaders.ACCEPT_LANGUAGE, "en")
                )
                .andExpect(status().isNoContent())
                .andDo(document(
                                "spexare-partner-remove",
                                preprocessRequest(prettyPrint(), modifyHeaders().removeMatching(HttpHeaders.CONTENT_LENGTH).removeMatching(HttpHeaders.HOST)),
                                preprocessResponse(prettyPrint(), modifyHeaders().removeMatching(HttpHeaders.CONTENT_LENGTH)),
                                pathParameters(
                                        parameterWithName("spexareId").description("The id of the spexare")
                                ),
                                secureRequestHeaders,
                                security(getRolesFromMethod(SpexareApi.class, "removePartner", UUID.class))
                        )
                );
    }

}
