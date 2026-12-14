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

package nu.fgv.register.server.media;

import nu.fgv.register.server.spexare.PublishedSpexare;
import nu.fgv.register.server.spexare.PublishedSpexare.Spexare;
import org.jspecify.annotations.Nullable;
import org.springframework.graphql.data.method.annotation.Argument;
import org.springframework.graphql.data.method.annotation.QueryMapping;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Controller;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

/**
 * The {@code MEDIA} role: Spexgram and Spexflix show some albums and videos only to those who were active in their spex,
 * and ask here which spex a logged-in user was active in. The user is their Keycloak subject; the answer is the spex
 * (each a spex or a revival, never its original or revivals besides) the spexare linked to the user has a spex activity
 * in, published or not. Nothing else about that spexare is answered.
 *
 * <p>Spexflix and Spexify also credit spexare on videos and tracks by id: their editors pick them by name here, and
 * their members, all logged in, see the names. Only published spexare are answered, with their nickname and name, as
 * Spexipedia's members see them.</p>
 *
 * @author Anders Jacobsson
 * @since 2.0
 */
@Controller
@PreAuthorize("hasRole('fgv-spexregister_MEDIA')")
public class MediaGraphqlApi {

    private final JdbcClient jdbc;
    private final PublishedSpexare publishedSpexare;

    public MediaGraphqlApi(final JdbcClient jdbc, final PublishedSpexare publishedSpexare) {
        this.jdbc = jdbc;
        this.publishedSpexare = publishedSpexare;
    }

    /**
     * The spex the user's spexare was active in; empty when the user is unknown or not linked to a spexare.
     */
    @QueryMapping
    @Transactional(readOnly = true)
    public List<UUID> mediaUserSpex(@Argument final String userId) {
        if (userId.isBlank()) {
            return List.of();
        }
        return jdbc.sql("""
                        SELECT DISTINCT sp.uuid
                        FROM user u
                        JOIN activity a ON a.spexare_id = u.spexare_id
                        JOIN spex_activity sa ON sa.activity_id = a.id
                        JOIN spex sp ON sp.id = sa.spex_id
                        WHERE u.external_id = :userId
                        ORDER BY sp.uuid""")
                .param("userId", userId)
                .query((rs, _) -> UUID.fromString(rs.getString(1)))
                .list();
    }

    /**
     * Published spexare among the ids, with their names.
     */
    @QueryMapping
    @Transactional(readOnly = true)
    public List<Spexare> mediaSpexare(@Argument final List<UUID> ids) {
        return publishedSpexare.byIds(ids, true);
    }

    /**
     * Published spexare whose name or nickname contains every word, for picking credits.
     */
    @QueryMapping
    @Transactional(readOnly = true)
    public List<Spexare> mediaSpexareSearch(@Argument final String q, @Argument final @Nullable Integer first) {
        return publishedSpexare.search(q, first);
    }
}
