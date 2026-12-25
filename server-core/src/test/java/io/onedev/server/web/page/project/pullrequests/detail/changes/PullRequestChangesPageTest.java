package io.onedev.server.web.page.project.pullrequests.detail.changes;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.apache.wicket.request.mapper.parameter.PageParameters;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import io.onedev.commons.utils.ExplicitException;
import io.onedev.server.model.CodeComment;
import io.onedev.server.model.PullRequest;
import io.onedev.server.model.PullRequestUpdate;
import io.onedev.server.model.support.CompareContext;
import io.onedev.server.web.page.project.blob.ProjectBlobPage;
import io.onedev.server.web.page.project.pullrequests.detail.changes.PullRequestChangesPage.State;

class PullRequestChangesPageTest {

    private final PullRequest request = new PullRequest();

    private final String first = "a".repeat(40);

    private final String second = "b".repeat(40);

    @BeforeEach
    void setUp() {
        addUpdate(first);
        addUpdate(second);
        addUpdate(first);
    }

    private void addUpdate(String head) {
        var update = new PullRequestUpdate();
        update.setId(request.getUpdates().size() + 1L);
        update.setHeadCommitHash(head);
        request.getUpdates().add(update);
    }

    @Test
    void defaultsToBaseAndLatestAndPinsResolvedRange() {
        var state = new State();
        state.readUpdates(request, new PageParameters(), null);
        assertEquals(0, state.sinceUpdateNumber);
        assertEquals(3, state.untilUpdateNumber);
        var pinned = new PageParameters();
        PullRequestChangesPage.fillParams(pinned, state);
        assertEquals("0", pinned.get("since-update").toString());
        assertEquals("3", pinned.get("until-update").toString());

        addUpdate(second);
        state.readUpdates(request, pinned, null);
        assertEquals(0, state.sinceUpdateNumber);
        assertEquals(3, state.untilUpdateNumber);
        state.readUpdates(request, new PageParameters().add("since-update", 2), null);
        assertEquals(2, state.sinceUpdateNumber);
        assertEquals(4, state.untilUpdateNumber);
        state.readUpdates(request, new PageParameters().add("until-update", 2), null);
        assertEquals(0, state.sinceUpdateNumber);
        assertEquals(2, state.untilUpdateNumber);
    }

    @Test
    void resolvesCommentToNewestMatchingHeadsUnlessRangeIsExplicit() {
        addUpdate(second);
        var context = new CompareContext();
        context.setPullRequest(request);
        context.setOldCommitHash(first);
        context.setNewCommitHash(second);
        var comment = new CodeComment();
        comment.setId(7L);
        comment.setCompareContext(context);
        var state = PullRequestChangesPage.getState(comment);
        assertEquals(3, state.sinceUpdateNumber);
        assertEquals(4, state.untilUpdateNumber);
        assertEquals(7L, state.commentId);
        state.readUpdates(request, new PageParameters().add("since-update", 1).add("until-update", 2), comment);
        assertEquals(1, state.sinceUpdateNumber);
        assertEquals(2, state.untilUpdateNumber);
    }

    @Test
    void waitsForAnEditToBecomeAnUpdateThenPinsItsNumber() {
        var head = "c".repeat(40);
        var params = new PageParameters().add("since-update", 3).add(ProjectBlobPage.PARAM_CREATED_COMMIT, head);
        var state = new State();
        state.readUpdates(request, params, null);
        assertEquals(head, state.createdCommitHash);
        addUpdate(head);
        addUpdate(second);
        state.readUpdates(request, params, null);
        assertNull(state.createdCommitHash);
        assertEquals(3, state.sinceUpdateNumber);
        assertEquals(4, state.untilUpdateNumber);
        var pinned = new PageParameters();
        PullRequestChangesPage.fillParams(pinned, state);
        assertNull(pinned.get(ProjectBlobPage.PARAM_CREATED_COMMIT).toString());
        assertEquals("4", pinned.get("until-update").toString());
    }

    @Test
    void rejectsMalformedUpdateNumbers() {
        var state = new State();
        assertThrows(ExplicitException.class,
                () -> state.readUpdates(request, new PageParameters().add("since-update", "x"), null));
        assertThrows(ExplicitException.class,
                () -> state.readUpdates(request, new PageParameters().add("until-update", "1.5"), null));
    }
}
