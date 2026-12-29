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

package nu.fgv.register.server.spexare.activity.task.actor;

import graphql.execution.DataFetcherResult;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import nu.fgv.register.server.spexare.activity.task.TaskActivityDto;
import nu.fgv.register.server.util.graphql.CountedWindow;
import nu.fgv.register.server.util.security.RequiresAdminOrEditor;
import nu.fgv.register.server.util.security.RequiresAdminOrEditorOrUser;
import nu.fgv.register.server.util.security.RequiresAdminOrEditorOrUserOrRevival;
import org.springframework.data.domain.Sort;
import org.springframework.graphql.data.method.annotation.Argument;
import org.springframework.graphql.data.method.annotation.LocalContextValue;
import org.springframework.graphql.data.ArgumentValue;
import org.springframework.graphql.data.method.annotation.BatchMapping;
import org.springframework.graphql.data.method.annotation.MutationMapping;
import org.springframework.graphql.data.method.annotation.QueryMapping;
import org.springframework.graphql.data.method.annotation.SchemaMapping;
import org.springframework.graphql.data.query.ScrollSubrange;
import org.springframework.stereotype.Controller;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static nu.fgv.register.server.util.graphql.GraphqlUtil.buildDataFetcherResult;
import static nu.fgv.register.server.util.graphql.GraphqlUtil.extractScrollRequest;

/**
 * The {@code Actor} mutations and the actors of a task activity.
 *
 * @author Anders Jacobsson
 * @since 2.0
 */
@Slf4j
@RequiredArgsConstructor
@Controller
public class ActorGraphqlApi {

    private final ActorService service;
    private final ActorCharacterService characterService;

    // characterId is bound by @Argument name under a different Java name: Spring GraphQL's schema inspection matches
    // parameters by Java name and does not see through ArgumentValue, so it would report a false nullness error.
    @MutationMapping("actorCreate")
    @RequiresAdminOrEditorOrUserOrRevival
    public DataFetcherResult<ActorDto> create(@Argument final UUID spexareId, @Argument final UUID activityId, @Argument final UUID taskActivityId, @Argument final String vocalId, @Valid @Argument final ActorCreateDto input,
                                              @Argument("characterId") final ArgumentValue<UUID> character) {
        final ActorDto actor = service.create(spexareId, activityId, taskActivityId, vocalId, input);

        if (character.isPresent()) {
            characterService.setCharacter(actor.getId(), character.value());
        }
        return buildDataFetcherResult(
                actor,
                Map.of(
                        "spexareId", spexareId,
                        "activityId", activityId,
                        "taskActivityId", taskActivityId,
                        "vocalId", vocalId
                )
        );
    }

    @MutationMapping("actorUpdate")
    @RequiresAdminOrEditorOrUser
    public DataFetcherResult<ActorDto> update(@Argument final UUID spexareId, @Argument final UUID activityId, @Argument final UUID taskActivityId, @Argument final String vocalId, @Valid @Argument final ActorUpdateDto input,
                                              @Argument("characterId") final ArgumentValue<UUID> character) {
        final ActorDto actor = service.update(spexareId, activityId, taskActivityId, vocalId, input.id(), input);

        if (character.isPresent()) {
            characterService.setCharacter(actor.getId(), character.value());
        }
        return buildDataFetcherResult(
                actor,
                Map.of(
                        "spexareId", spexareId,
                        "activityId", activityId,
                        "taskActivityId", taskActivityId,
                        "vocalId", vocalId
                )
        );
    }

    @MutationMapping("actorDelete")
    @RequiresAdminOrEditorOrUser
    public void delete(@Argument final UUID spexareId, @Argument final UUID activityId, @Argument final UUID taskActivityId, @Argument final String vocalId, @Argument final UUID id) {
        service.deleteById(spexareId, activityId, taskActivityId, vocalId, id);
    }

    @SchemaMapping(typeName = "TaskActivity", field = "actorsPaged")
    @RequiresAdminOrEditorOrUserOrRevival
    public CountedWindow<ActorDto> retrieveByTaskActivity(@LocalContextValue("spexareId") final UUID spexareId,
                                                          @LocalContextValue("activityId") final UUID activityId,
                                                          final TaskActivityDto dto,
                                                          final ScrollSubrange subrange,
                                                          @Argument final Optional<String> filter,
                                                          final Optional<Sort> sort) {
        return service.findByTaskActivity(
                spexareId,
                activityId,
                dto.getId(),
                filter.orElse(""),
                extractScrollRequest(subrange),
                sort.orElse(Sort.unsorted())
        );
    }

    @SchemaMapping(typeName = "TaskActivity", field = "actors")
    @RequiresAdminOrEditorOrUserOrRevival
    public List<ActorDto> retrieveByTaskActivity(@LocalContextValue("spexareId") final UUID spexareId,
                                                 @LocalContextValue("activityId") final UUID activityId,
                                                 final TaskActivityDto dto) {
        return service.findByTaskActivity(spexareId, activityId, dto.getId());
    }


    @BatchMapping(typeName = "Actor", field = "character")
    public Map<ActorDto, ActorCharacterService.CharacterDto> character(final List<ActorDto> actors) {
        final Map<UUID, ActorCharacterService.CharacterDto> characters = characterService.charactersByActors(actors.stream().map(ActorDto::getId).toList());
        final Map<ActorDto, ActorCharacterService.CharacterDto> result = new java.util.HashMap<>();

        actors.forEach(actor -> {
            if (characters.containsKey(actor.getId())) {
                result.put(actor, characters.get(actor.getId()));
            }
        });
        return result;
    }

    @QueryMapping("actorUnlinkedPaged")
    @RequiresAdminOrEditor
    public CountedWindow<UnlinkedActorDto> unlinked(final ScrollSubrange subrange, final Optional<Sort> sort) {
        return characterService.findUnlinked(extractScrollRequest(subrange), sort.orElse(Sort.unsorted()));
    }

    @QueryMapping("spexCharacters")
    @RequiresAdminOrEditorOrUserOrRevival
    public List<ActorCharacterService.CharacterDto> spexCharacters(@Argument final UUID spexId) {
        return characterService.charactersOf(spexId);
    }
}
