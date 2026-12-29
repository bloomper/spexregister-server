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

import lombok.Getter;
import nu.fgv.register.server.spexare.activity.Activity_;
import nu.fgv.register.server.spexare.activity.task.TaskActivity;
import nu.fgv.register.server.spexare.activity.task.TaskActivity_;
import nu.fgv.register.server.util.filter.BaseSpecification;
import nu.fgv.register.server.util.filter.FilterCriteria;
import org.springframework.data.jpa.domain.Specification;

import java.util.UUID;

/**
 * Filters on actors for the {@code filter} expressions of {@link nu.fgv.register.server.util.filter.FilterParser}.
 *
 * @author Anders Jacobsson
 * @since 2.0
 */
@Getter
public class ActorSpecification extends BaseSpecification<Actor> {

    public static final ActorSpecification NO_FILTER = new ActorSpecification();

    private ActorSpecification() {
    }

    public ActorSpecification(final FilterCriteria criteria) {
        super(criteria);
    }

    public static Specification<Actor> hasId(final UUID id) {
        return (root, query, criteriaBuilder) -> criteriaBuilder.equal(root.get(Actor_.uuid), id);
    }

    public static Specification<Actor> hasTaskActivity(final TaskActivity taskActivity) {
        return (root, query, criteriaBuilder) -> criteriaBuilder.equal(root.get(Actor_.taskActivity), taskActivity);
    }

    /**
     * Actors in a spex with a free-text role and no character: those {@link ActorCharacterService#linkByRole} tried and
     * could not link.
     */
    public static Specification<Actor> isUnlinked() {
        return (root, _, criteriaBuilder) -> {
            root.join(Actor_.taskActivity).join(TaskActivity_.activity).join(Activity_.spexActivity);

            return criteriaBuilder.and(
                    criteriaBuilder.isNull(root.get(Actor_.character)),
                    criteriaBuilder.isNotNull(root.get(Actor_.role)),
                    criteriaBuilder.notEqual(root.get(Actor_.role), ""));
        };
    }

}
