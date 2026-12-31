package io.onedev.server.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.*;

import java.nio.charset.StandardCharsets;
import java.util.Date;
import java.util.List;

import org.eclipse.jgit.lib.ObjectId;
import org.eclipse.jgit.revwalk.RevCommit;
import org.junit.jupiter.api.Test;

import io.onedev.server.exception.NotAcceptableException;
import io.onedev.server.git.pullrequest.ComparisonBase;
import io.onedev.server.util.BranchSemantic;

class PullRequestTest {

    private final PullRequest request = new PullRequest();

    @Test
    void preservesSingleCommitSubjectWithoutBranchPrefix() {
        for (var subject : List.of("fix(sql): example text",
                "fix(sql): SQL-Korrekturdateien müssen übersprungen werden",
                "feat(api)!: Change response format", "Update documentation")) {
            for (var branch : List.of("sql-correction", "fix/sql-correction",
                    "fix-sql-correction", "fix_sql_correction", "wip/fix/sql-correction")) {
                request.setSourceBranch(branch);
                assertEquals(subject, request.generateTitleFromSingleCommit(commit(subject)), branch);
            }
        }
    }

    @Test
    void removesIssueSuffixFromSingleCommitTitle() {
        for (var suffix : List.of(" (#3063)", " (OD-3063)")) {
            assertEquals("fix(sql): example text", request.generateTitleFromSingleCommit(
                    commit("fix(sql): example text" + suffix)));
        }
    }

    @Test
    void leavesDescriptionEmptyForSubjectOnlyCommit() {
        for (var ending : List.of("", "\n", "\n\n", "\n\n  \n")) {
            assertNull(request.generateDescriptionFromSingleCommit(
                    commit("fix(sql): SQL-Korrekturdateien müssen übersprungen werden" + ending)));
        }
    }

    @Test
    void preservesBodyAndFooterWithoutIncludingSubject() {
        var subject = "feat(sql)!: Change correction handling";
        var body = "SQL-Korrekturdateien müssen übersprungen werden.\nKeep this second line."
                + "\n\nBREAKING CHANGE: Correction files are skipped.\n\nCloses #3063";
        var commit = commit(subject + "\n\n" + body + "\n");

        assertEquals(subject, request.generateTitleFromSingleCommit(commit));
        assertEquals(body, request.generateDescriptionFromSingleCommit(commit));
    }

    @Test
    void workInProgressIsIndependentOfTitleAndBlocksMerging() {
        request.setTitle("[WIP] A normal title now");
        assertFalse(request.isWorkInProgress());
        request.setWorkInProgress(true);
        request.setTitle("Ready-looking title");
        assertTrue(request.isWorkInProgress());
        assertEquals("Pull request is work in progress", request.checkMergeCondition());
        request.setWorkInProgress(false);
        assertFalse(request.isWorkInProgress());
        assertEquals("Ready-looking title", request.getTitle());
    }

    @Test
    void generatedTitlePrefixContainsOnlyWorkType() {
        assertEquals("fix: ", request.getTitlePrefix(new BranchSemantic(true, "fix", "bug")));
        assertEquals("", request.getTitlePrefix(new BranchSemantic(true, null, "bug")));
    }

    @Test
    void selectsNewestMatchingHeadsInOrderAndRejectsUnknownBoundaries() {
        var base = new ComparisonBase(ObjectId.fromString("a".repeat(40)), true);
        var first = "b".repeat(40);
        var second = "c".repeat(40);
        var third = "d".repeat(40);
        var pr = spy(request);
        doReturn(base).when(pr).getComparisonBase(false);
        for (String head : List.of(first, second, first, second, third, first)) {
            var update = spy(new PullRequestUpdate());
            long id = pr.getUpdates().size() + 1;
            update.setId(id);
            update.setDate(new Date(id));
            update.setHeadCommitHash(head);
            update.recordTarget(base.commit());
            doReturn(base).when(update).getComparisonBase(base.commit());
            pr.getUpdates().add(update);
        }

        var zero = ObjectId.zeroId().name();
        assertEquals(new PullRequest.UpdateComparison(zero, first, base), pr.getUpdateComparison(0, 6));
        assertEquals(new PullRequest.UpdateRange(0, 4), pr.getUpdateRange(zero, second));
        assertEquals(new PullRequest.UpdateComparison(zero, second, base), pr.getUpdateComparison(zero, second));
        assertThrows(NotAcceptableException.class, () -> pr.getUpdateRange(base.commit().name(), second));
        assertEquals(new PullRequest.UpdateRange(3, 4), pr.getUpdateRange(first, second));
        assertEquals(new PullRequest.UpdateRange(4, 6), pr.getUpdateRange(second, first));
        assertEquals(new PullRequest.UpdateComparison(first, second, new ComparisonBase(ObjectId.fromString(first), true)),
                pr.getUpdateComparison(1, 2));
        verify(pr.getSortedUpdates().get(1)).getComparisonBase(base.commit());
        assertEquals(pr.getUpdateComparison(3, 4), pr.getUpdateComparison(first, second));
        assertThrows(NotAcceptableException.class, () -> pr.getUpdateComparison(third, second));
        assertThrows(NotAcceptableException.class, () -> pr.getUpdateComparison(first, "f".repeat(40)));
        assertEquals(0, pr.getUpdateNumberBefore(new Date(1)));
        assertEquals(3, pr.getUpdateNumberBefore(new Date(4)));
    }

    @Test
    void rejectsInvalidUpdateNumbers() {
        for (long id = 1; id <= 2; id++) {
            var update = new PullRequestUpdate();
            update.setId(id);
            request.getUpdates().add(update);
        }
        assertThrows(NotAcceptableException.class, () -> request.getUpdateComparison(-1, 1));
        assertThrows(NotAcceptableException.class, () -> request.getUpdateComparison(0, 0));
        assertThrows(NotAcceptableException.class, () -> request.getUpdateComparison(1, 1));
        assertThrows(NotAcceptableException.class, () -> request.getUpdateComparison(2, 1));
        assertThrows(NotAcceptableException.class, () -> request.getUpdateComparison(0, 3));
    }

    private RevCommit commit(String message) {
        return RevCommit.parse(("tree 0000000000000000000000000000000000000000\n"
                + "author Test <test@example.com> 0 +0000\n"
                + "committer Test <test@example.com> 0 +0000\n\n" + message)
                .getBytes(StandardCharsets.UTF_8));
    }
}
