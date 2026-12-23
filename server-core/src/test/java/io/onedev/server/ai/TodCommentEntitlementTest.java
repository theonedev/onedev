package io.onedev.server.ai;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import jakarta.mail.internet.InternetAddress;

import org.junit.jupiter.api.Test;

import io.onedev.server.model.Issue;
import io.onedev.server.model.IssueComment;
import io.onedev.server.model.Project;
import io.onedev.server.model.PullRequest;
import io.onedev.server.model.PullRequestComment;
import io.onedev.server.model.User;

class TodCommentEntitlementTest {

	@Test
	void evaluatesIssueAndPullRequestCommentsForTheSpecifiedAi() {
		var author = mock(User.class);
		when(author.getId()).thenReturn(1L);
		var ai = new User();
		ai.setType(User.Type.AI);
		var issue = new Issue();
		var comment = new IssueComment();
		comment.setUser(author);
		issue.getComments().add(comment);
		var request = new PullRequest();
		var review = new PullRequestComment();
		review.setUser(author);
		request.getComments().add(review);

		assertFalse(IssueHelper.getComments(issue, null).get(0).containsKey("authorEntitledToAi"));
		assertFalse(PullRequestHelper.getComments(request, null).get(0).containsKey("authorEntitledToAi"));
		for (boolean entitled : new boolean[] {true, false}) {
			when(author.isEntitledToAi(ai)).thenReturn(entitled);
			assertEquals(entitled, IssueHelper.getComments(issue, ai).get(0).get("authorEntitledToAi"));
			assertEquals(entitled, PullRequestHelper.getComments(request, ai).get(0).get("authorEntitledToAi"));
		}
	}

	@Test
	void onlyExternalMailUsesProjectEntitlementForSystemComments() throws Exception {
		var ai = new User();
		ai.setType(User.Type.AI);
		var project = mock(Project.class);
		when(project.isEntitledToAi(ai)).thenReturn(true);
		var issue = new Issue();
		issue.setProject(project);
		var system = new User();
		system.setId(User.SYSTEM_ID);
		var comment = new IssueComment();
		comment.setIssue(issue);
		comment.setUser(system);
		issue.getComments().add(comment);
		assertEquals(false, IssueHelper.getComments(issue, ai).get(0).get("authorEntitledToAi"));
		comment.setOnBehalfOf(new InternetAddress("sender@example.org"));
		assertEquals(true, IssueHelper.getComments(issue, ai).get(0).get("authorEntitledToAi"));
		when(project.isEntitledToAi(ai)).thenReturn(false);
		assertEquals(false, IssueHelper.getComments(issue, ai).get(0).get("authorEntitledToAi"));
	}
}
