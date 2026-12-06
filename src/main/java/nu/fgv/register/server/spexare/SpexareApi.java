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

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import nu.fgv.register.server.audit.AuditApi;
import nu.fgv.register.server.audit.AuditPurgeService;
import nu.fgv.register.server.audit.AuditedType;
import nu.fgv.register.server.impex.JobApi;
import nu.fgv.register.server.impex.JobService;
import nu.fgv.register.server.impex.model.ImpexType;
import nu.fgv.register.server.impex.model.JobReferenceDto;
import nu.fgv.register.server.impex.model.ReportType;
import nu.fgv.register.server.spexare.activity.ActivityApi;
import nu.fgv.register.server.spexare.address.AddressApi;
import nu.fgv.register.server.spexare.consent.ConsentApi;
import nu.fgv.register.server.spexare.membership.MembershipApi;
import nu.fgv.register.server.spexare.tagging.TaggingApi;
import nu.fgv.register.server.spexare.toggle.ToggleApi;
import nu.fgv.register.server.util.FileUtil;
import nu.fgv.register.server.util.error.BadRequestException;
import nu.fgv.register.server.util.error.InternalErrorException;
import nu.fgv.register.server.util.error.ResourceNoValueException;
import nu.fgv.register.server.util.error.ResourceNotFoundException;
import nu.fgv.register.server.util.search.AggregationFilter;
import nu.fgv.register.server.util.search.PagedWithFacetsModel;
import nu.fgv.register.server.util.search.PagedWithFacetsResourcesAssembler;
import nu.fgv.register.server.util.security.RequiresAdminOrEditor;
import nu.fgv.register.server.util.security.RequiresAdminOrEditorOrUser;
import org.jspecify.annotations.Nullable;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.Resource;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.util.Pair;
import org.springframework.data.web.PagedResourcesAssembler;
import org.springframework.data.web.SortDefault;
import org.springframework.hateoas.EntityModel;
import org.springframework.hateoas.Link;
import org.springframework.hateoas.MediaTypes;
import org.springframework.hateoas.PagedModel;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import static nu.fgv.register.server.util.security.SecurityUtil.isAdministrator;
import static org.springframework.hateoas.server.mvc.WebMvcLinkBuilder.linkTo;
import static org.springframework.hateoas.server.mvc.WebMvcLinkBuilder.methodOn;
import static org.springframework.util.StringUtils.hasText;

/**
 * The spexare REST API under {@code /api/spexare}, documented by the REST Docs tests.
 *
 * @author Anders Jacobsson
 * @since 2.0
 */
@Slf4j
@RequiredArgsConstructor
@RestController
@RequestMapping(path = "/api/spexare", version = "1.0")
public class SpexareApi {

    private final SpexareService service;
    private final JobService jobService;
    private final AuditPurgeService auditPurgeService;
    private final SpexareRemovalRequestService removalRequestService;
    private final PagedResourcesAssembler<SpexareDto> pagedResourcesAssembler;
    private final PagedWithFacetsResourcesAssembler<SpexareDto> pagedWithFacetsResourcesAssembler;

    @GetMapping(produces = MediaTypes.HAL_JSON_VALUE, params = {"!q", "!type"})
    @RequiresAdminOrEditorOrUser
    public ResponseEntity<PagedModel<EntityModel<SpexareDto>>> retrieve(@SortDefault(sort = Spexare_.FIRST_NAME, direction = Sort.Direction.ASC) final Pageable pageable,
                                                                        @RequestParam(required = false, defaultValue = Spexare_.PUBLISHED + ":true") final String filter) {
        final PagedModel<EntityModel<SpexareDto>> paged = pagedResourcesAssembler.toModel(service.find(filter, pageable));

        paged.getContent().forEach(this::addLinks);

        return ResponseEntity.ok(paged);
    }

    @GetMapping(produces = MediaTypes.HAL_JSON_VALUE, params = {"q"})
    @RequiresAdminOrEditorOrUser
    public ResponseEntity<PagedWithFacetsModel<EntityModel<SpexareDto>>> search(@RequestParam final String q,
                                                                                @Nullable @RequestParam(required = false) final List<String> aggregations,
                                                                                @SortDefault(sort = "score", direction = Sort.Direction.DESC) final Pageable pageable) {
        final List<AggregationFilter> aggregationFilterList = Optional.ofNullable(aggregations)
                .orElse(Collections.emptyList())
                .stream()
                .map(this::parseAggregation)
                .toList();

        final PagedWithFacetsModel<EntityModel<SpexareDto>> paged = pagedWithFacetsResourcesAssembler.toModel(service.search(q, aggregationFilterList, pageable));

        paged.getContent().forEach(this::addLinks);

        return ResponseEntity.ok(paged);
    }

    @GetMapping(params = {"type"}, produces = MediaTypes.HAL_JSON_VALUE)
    @RequiresAdminOrEditor
    public ResponseEntity<JobReferenceDto> retrieve(@Nullable @RequestParam(required = false) final List<UUID> ids,
                                                    @RequestParam(required = false, defaultValue = "") final String filter,
                                                    @RequestParam(required = false) final String reportType,
                                                    @RequestParam final String type,
                                                    final Locale locale) {
        final Long jobId = jobService.createExportJob(SpexareExportService.class, Optional.ofNullable(ids).orElse(Collections.emptyList()), filter, ImpexType.fromValue(type), hasText(reportType) ? ReportType.fromValue(reportType) : null, locale);

        return ResponseEntity
                .status(HttpStatus.ACCEPTED)
                .location(linkTo(methodOn(JobApi.class).results(jobId)).toUri())
                .body(JobReferenceDto.builder()
                        .id(jobId)
                        .build());
    }

    @RequestMapping(method = {RequestMethod.POST, RequestMethod.PUT}, params = {"type"})
    @RequiresAdminOrEditor
    public ResponseEntity<JobReferenceDto> createAndUpdate(@RequestBody final byte[] file,
                                                           @RequestParam final String type,
                                                           final Locale locale) {
        final Long jobId = jobService.createImportJob(SpexareImportService.class, file, ImpexType.fromValue(type), locale);

        return ResponseEntity
                .status(HttpStatus.ACCEPTED)
                .location(linkTo(methodOn(JobApi.class).results(jobId)).toUri())
                .body(JobReferenceDto.builder()
                        .id(jobId)
                        .build());
    }

    @RequestMapping(method = {RequestMethod.POST, RequestMethod.PUT}, params = {"type"}, consumes = {"multipart/form-data"})
    @RequiresAdminOrEditor
    public ResponseEntity<JobReferenceDto> createAndUpdate(@RequestParam("file") final MultipartFile file,
                                                           @RequestParam final String type,
                                                           final Locale locale) {
        try {
            return createAndUpdate(file.getBytes(), type, locale);
        } catch (final IOException e) {
            throw new InternalErrorException(e.getMessage());
        }
    }

    @PostMapping(produces = MediaTypes.HAL_JSON_VALUE)
    @RequiresAdminOrEditor
    public ResponseEntity<EntityModel<SpexareDto>> create(@Valid @RequestBody final SpexareCreateDto dto) {
        final SpexareDto newDto = service.create(dto);

        return ResponseEntity.created(linkTo(methodOn(SpexareApi.class).retrieve(newDto.getId())).toUri())
                .body(EntityModel.of(newDto, getLinks(newDto)));
    }

    @GetMapping(value = "/me", produces = MediaTypes.HAL_JSON_VALUE)
    @RequiresAdminOrEditorOrUser
    public ResponseEntity<EntityModel<SpexareDto>> retrieveMe() {
        return service.findByCurrentUser()
                .map(dto -> ResponseEntity.ok(EntityModel.of(dto, getLinks(dto))))
                .orElseGet(() -> ResponseEntity.notFound().build());
    }

    @GetMapping(value = "/me", params = {"type"}, produces = MediaTypes.HAL_JSON_VALUE)
    @RequiresAdminOrEditorOrUser
    public ResponseEntity<JobReferenceDto> exportMe(@RequestParam final String type, final Locale locale) {
        final UUID id = service.findByCurrentUser()
                .map(SpexareDto::getId)
                .orElseThrow(() -> new ResourceNotFoundException(Spexare.class, "me"));
        final Long jobId = jobService.createExportJob(SpexareExportService.class, List.of(id), "", ImpexType.fromValue(type), null, locale);

        return ResponseEntity
                .status(HttpStatus.ACCEPTED)
                .location(linkTo(methodOn(JobApi.class).results(jobId)).toUri())
                .body(JobReferenceDto.builder()
                        .id(jobId)
                        .build());
    }

    @PostMapping(value = "/me/removal-request", consumes = MediaType.APPLICATION_JSON_VALUE)
    @RequiresAdminOrEditorOrUser
    public ResponseEntity<Void> requestRemoval(@RequestBody final SpexareRemovalRequestDto dto) {
        removalRequestService.request(dto.reason());

        return ResponseEntity.accepted().build();
    }

    @GetMapping(value = "/{id}", produces = MediaTypes.HAL_JSON_VALUE)
    @RequiresAdminOrEditorOrUser
    public ResponseEntity<EntityModel<SpexareDto>> retrieve(@PathVariable final UUID id) {
        final SpexareDto dto = service.findById(id);

        return ResponseEntity.ok(EntityModel.of(dto, getLinks(dto)));
    }

    @PutMapping(value = "/{id}", produces = MediaTypes.HAL_JSON_VALUE)
    @RequiresAdminOrEditorOrUser
    public ResponseEntity<EntityModel<SpexareDto>> update(@PathVariable final UUID id, @Valid @RequestBody final SpexareUpdateDto dto) {
        if (!Objects.equals(id, dto.id())) {
            return ResponseEntity.badRequest().build();
        }

        final SpexareDto updatedDto = service.update(dto);

        return ResponseEntity.ok(EntityModel.of(updatedDto, getLinks(updatedDto)));
    }

    @PatchMapping(value = "/{id}", produces = MediaTypes.HAL_JSON_VALUE)
    @RequiresAdminOrEditorOrUser
    public ResponseEntity<EntityModel<SpexareDto>> partialUpdate(@PathVariable final UUID id, @Valid @RequestBody final SpexareUpdateDto dto) {
        if (!Objects.equals(id, dto.id())) {
            return ResponseEntity.badRequest().build();
        }

        final SpexareDto updatedDto = service.partialUpdate(dto);

        return ResponseEntity.ok(EntityModel.of(updatedDto, getLinks(updatedDto)));
    }

    @DeleteMapping("/{id}")
    @RequiresAdminOrEditorOrUser
    public ResponseEntity<Object> delete(@PathVariable final UUID id, @RequestParam(defaultValue = "false") final boolean purge) {
        if (purge && !isAdministrator()) {
            throw new AccessDeniedException("Access denied");
        }
        service.deleteById(id);
        if (purge) {
            auditPurgeService.purgeSpexare(id);
        }

        return ResponseEntity.noContent().build();
    }

    @GetMapping("/{spexareId}/image")
    @RequiresAdminOrEditorOrUser
    public ResponseEntity<Resource> downloadImage(@PathVariable final UUID spexareId) {
        final Pair<byte[], String> image = service.getImage(spexareId);

        return ResponseEntity.ok()
                .contentType(MediaType.valueOf(image.getSecond()))
                .header("Content-Security-Policy", FileUtil.IMAGE_CONTENT_SECURITY_POLICY)
                .header("X-Content-Type-Options", "nosniff")
                .body(new ByteArrayResource(image.getFirst()));
    }

    @RequestMapping(value = "/{spexareId}/image", method = {RequestMethod.POST, RequestMethod.PUT}, consumes = {MediaType.IMAGE_PNG_VALUE, MediaType.IMAGE_JPEG_VALUE, FileUtil.IMAGE_WEBP_VALUE, MediaType.IMAGE_GIF_VALUE, FileUtil.IMAGE_TIFF_VALUE, FileUtil.IMAGE_HEIC_VALUE, FileUtil.IMAGE_HEIF_VALUE, FileUtil.IMAGE_SVG_VALUE})
    @RequiresAdminOrEditorOrUser
    public ResponseEntity<Object> uploadImage(@PathVariable final UUID spexareId, @RequestBody final byte[] file) {
        service.saveImage(spexareId, file);

        return ResponseEntity.noContent().build();
    }

    @RequestMapping(value = "/{spexareId}/image", method = {RequestMethod.POST, RequestMethod.PUT}, consumes = {"multipart/form-data"})
    @RequiresAdminOrEditorOrUser
    public ResponseEntity<Object> uploadImage(@PathVariable final UUID spexareId, @RequestParam("file") final MultipartFile file) {
        try {
            return uploadImage(spexareId, file.getBytes());
        } catch (final IOException e) {
            throw new InternalErrorException(e.getMessage());
        }
    }

    @DeleteMapping("/{spexareId}/image")
    @RequiresAdminOrEditorOrUser
    public ResponseEntity<Object> deleteImage(@PathVariable final UUID spexareId) {
        service.deleteImage(spexareId);

        return ResponseEntity.noContent().build();
    }

    @GetMapping(value = "/{spexareId}/partner", produces = MediaTypes.HAL_JSON_VALUE)
    @RequiresAdminOrEditorOrUser
    public ResponseEntity<EntityModel<SpexareDto>> retrievePartner(@PathVariable final UUID spexareId) {
        final SpexareDto dto = service.findPartnerBySpexare(spexareId)
                .orElseThrow(() -> new ResourceNoValueException(Spexare.class, Spexare_.PARTNER, spexareId));

        return ResponseEntity.ok(EntityModel.of(dto, getLinks(dto)));
    }

    @PutMapping(value = "/{spexareId}/partner/{id}", produces = MediaTypes.HAL_JSON_VALUE)
    @RequiresAdminOrEditorOrUser
    public ResponseEntity<Object> addPartner(@PathVariable final UUID spexareId, @PathVariable final UUID id) {
        service.addPartner(spexareId, id);

        return ResponseEntity.noContent().build();
    }

    @DeleteMapping(value = "/{spexareId}/partner", produces = MediaTypes.HAL_JSON_VALUE)
    @RequiresAdminOrEditorOrUser
    public ResponseEntity<Object> removePartner(@PathVariable final UUID spexareId) {
        service.removePartner(spexareId);

        return ResponseEntity.noContent().build();
    }

    private void addLinks(final EntityModel<SpexareDto> entity) {
        entity.getContent().add(getLinks(entity.getContent()));
    }

    void addLinks(final SpexareDto dto) {
        dto.add(getLinks(dto));
    }

    public List<Link> getLinks(final SpexareDto dto) {
        final List<Link> links = new ArrayList<>();
        links.add(linkTo(methodOn(SpexareApi.class).retrieve(dto.getId())).withSelfRel());
        if (hasText(dto.getImageUrl())) {
            links.add(Link.of(dto.getImageUrl()).withRel("image"));
        } else {
            links.add(linkTo(methodOn(SpexareApi.class).downloadImage(dto.getId())).withRel("image"));
        }
        links.add(linkTo(methodOn(ActivityApi.class).retrieve(dto.getId(), Pageable.unpaged())).withRel("activities"));
        links.add(linkTo(methodOn(MembershipApi.class).retrieve(dto.getId(), Pageable.unpaged(), "")).withRel("memberships"));
        links.add(linkTo(methodOn(ConsentApi.class).retrieve(dto.getId(), Pageable.unpaged())).withRel("consents"));
        links.add(linkTo(methodOn(ToggleApi.class).retrieve(dto.getId(), Pageable.unpaged())).withRel("toggles"));
        links.add(linkTo(methodOn(AddressApi.class).retrieve(dto.getId(), Pageable.unpaged(), "")).withRel("addresses"));
        links.add(linkTo(methodOn(TaggingApi.class).retrieve(dto.getId(), Pageable.unpaged())).withRel("tags"));
        links.add(linkTo(methodOn(SpexareApi.class).retrievePartner(dto.getId())).withRel("partner"));
        links.add(linkTo(methodOn(AuditApi.class).retrieve(AuditedType.SPEXARE, String.valueOf(dto.getId()))).withRel("revisions"));

        return links;
    }

    private AggregationFilter parseAggregation(final String aggregation) {
        final String[] parts = aggregation.split(":", 2);

        if (parts.length != 2) {
            throw new BadRequestException("Invalid aggregation %s, expected name:value".formatted(aggregation));
        }

        return new AggregationFilter(parts[0], parts[1]);
    }

}
