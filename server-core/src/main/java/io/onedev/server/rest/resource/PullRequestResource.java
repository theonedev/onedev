package io.onedev.server.rest.resource;

import static java.util.stream.Collectors.toList;

import java.io.InputStream;
import java.io.Serial;
import java.io.Serializable;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import io.onedev.server.service.*;
import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.DELETE;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.NotAcceptableException;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;

import org.apache.shiro.authz.UnauthenticatedException;
import org.apache.shiro.authz.UnauthorizedException;
import org.jspecify.annotations.Nullable;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

import io.onedev.commons.utils.StringUtils;
import io.onedev.server.attachment.AttachmentService;
import io.onedev.server.data.migration.VersionedXmlDoc;
import io.onedev.server.model.Build;
import io.onedev.server.model.CodeComment;
import io.onedev.server.model.PullRequest;
import io.onedev.server.model.PullRequestAssignment;
import io.onedev.server.model.PullRequestChange;
import io.onedev.server.model.PullRequestComment;
import io.onedev.server.model.PullRequestLabel;
import io.onedev.server.model.PullRequestReview;
import io.onedev.server.model.PullRequestReview.Status;
import io.onedev.server.model.PullRequestUpdate;
import io.onedev.server.model.PullRequestWatch;
import io.onedev.server.model.User;
import io.onedev.server.model.support.pullrequest.MergePreview;
import io.onedev.server.model.support.pullrequest.MergeStrategy;
import io.onedev.server.rest.annotation.Api;
import io.onedev.server.rest.annotation.EntityCreate;
import io.onedev.server.rest.resource.support.RestConstants;
import io.onedev.server.search.entity.pullrequest.PullRequestQuery;
import io.onedev.server.security.SecurityUtils;
import io.onedev.server.service.CodeCommentService.PublishAction;
import io.onedev.server.util.CodeCommentDraft;
import io.onedev.server.util.ProjectAndBranch;
import io.onedev.server.web.page.help.ApiHelpUtils;
import io.onedev.server.web.page.help.ValueInfo;

@Api(name="Pull Request", description="In most cases, pull request resource is operated with pull request id, which is different from pull request number. "
		+ "To get pull request id of a particular pull request number, use the <a href='/~help/api/io.onedev.server.rest.PullRequestResource/queryBasicInfo'>Query Basic Info</a> operation with query for "
		+ "instance <code>&quot;Number&quot; is &quot;path/to/project#100&quot;</code> or <code>&quot;Number&quot; is &quot;PROJECTKEY-100&quot;</code>")
@Path("/pulls")
@Consumes(MediaType.APPLICATION_JSON)
@Produces(MediaType.APPLICATION_JSON)
@Singleton
public class PullRequestResource {

	@Inject
	private PullRequestService pullRequestService;
	
	@Inject
	private PullRequestChangeService pullRequestChangeService;

	@Inject
	private PullRequestReviewService pullRequestReviewService;

	@Inject
	private CodeCommentService codeCommentService;

	@Inject
	private PullRequestAssignmentService pullRequestAssignmentService;
	
	@Inject
	private UserService userService;

	@Inject
	private ObjectMapper objectMapper;

	@Inject
	private AuditService auditService;

	@Inject
	private AttachmentService attachmentService;

	@Inject
	private UrlService urlService;

	@Inject
	private IssueService issueService;

	@Api(order=100, exampleProvider="getPullRequestExample", description="For an open pull request, save "
			+ "<code>mergePlanToken</code> before reviewing and pass it as a query parameter when merging. "
			+ "It covers the pull requests in the merge plan, their source heads, target branch names and merge strategies.")
	@Path("/{requestId}")
	@GET
	public Map<String, Object> getPullRequest(@PathParam("requestId") Long requestId) {
		var request = getReadablePullRequest(requestId);
		var detail = objectMapper.convertValue(request, new TypeReference<Map<String, Object>>() {});
		if (request.isOpen())
			detail.put("mergePlanToken", pullRequestService.getMergePlanToken(request));
		return detail;
	}

	@SuppressWarnings("unused")
	private static Map<String, Object> getPullRequestExample() {
		var detail = ApiHelpUtils.getExampleMap(PullRequest.class, ValueInfo.Origin.READ_BODY);
		detail.put("mergePlanToken", "0123456789abcdef".repeat(4));
		return detail;
	}

	private PullRequest getReadablePullRequest(Long requestId) {
		var request = pullRequestService.load(requestId);
		if (!SecurityUtils.canReadCode(request.getProject()))
			throw new UnauthorizedException();
		return request;
	}

	@Api(order=150, description = "Get list of <a href='/~help/api/io.onedev.server.rest.PullRequestLabelResource'>labels</a>")
	@Path("/{requestId}/labels")
	@GET
	public Collection<PullRequestLabel> getLabels(@PathParam("requestId") Long requestId) {
		PullRequest pullRequest = pullRequestService.load(requestId);
		if (!SecurityUtils.canReadCode(pullRequest.getProject()))
			throw new UnauthorizedException();
		return pullRequest.getLabels();
	}

	@Api(order=200)
	@Path("/{requestId}/merge-preview")
    @GET
    public MergePreview getMergePreview(@PathParam("requestId") Long requestId) {
		PullRequest pullRequest = pullRequestService.load(requestId);
    	if (!SecurityUtils.canReadCode(pullRequest.getProject())) 
			throw new UnauthorizedException();
		return pullRequest.getCurrentMergePreview();
    }
	
	@Api(order=300, exampleProvider = "getAssignmentsExample")
	@Path("/{requestId}/assignments")
    @GET
    public Collection<Map<String, Object>> getAssignments(@PathParam("requestId") Long requestId) {
		PullRequest pullRequest = pullRequestService.load(requestId);
    	if (!SecurityUtils.canReadCode(pullRequest.getProject())) 
			throw new UnauthorizedException();

		var typeReference = new TypeReference<HashMap<String, Object>>() {};
    	return pullRequest.getAssignments().stream()
				.map(it-> {
					var map = objectMapper.convertValue(it, typeReference); 
					map.remove("id"); 
					return map;
				}).collect(toList());
    }
	
	@Api(order=400, exampleProvider = "getReviewsExample")
	@Path("/{requestId}/reviews")
    @GET
    public Collection<Map<String, Object>> getReviews(@PathParam("requestId") Long requestId) {
		PullRequest pullRequest = pullRequestService.load(requestId);
    	if (!SecurityUtils.canReadCode(pullRequest.getProject())) 
			throw new UnauthorizedException();

        var typeReference = new TypeReference<HashMap<String, Object>>() {};
    	return pullRequest.getReviews().stream()
    			.filter(it-> it.getStatus() != Status.EXCLUDED)
				.map(it-> {
					var map = objectMapper.convertValue(it, typeReference);
					map.remove("id");
					return map;
				}).collect(toList());
    }

	@SuppressWarnings("unused")
	private static Collection<Map<String, Object>> getAssignmentsExample() {
		var assignments = new ArrayList<Map<String, Object>>();
		var map = ApiHelpUtils.getExampleMap(PullRequestAssignment.class, ValueInfo.Origin.READ_BODY);
		map.remove("id");
		assignments.add(map);
		return assignments;
	}

	@SuppressWarnings("unused")
	private static Collection<Map<String, Object>> getReviewsExample() {
		var reviews = new ArrayList<Map<String, Object>>();
		var map = ApiHelpUtils.getExampleMap(PullRequestReview.class, ValueInfo.Origin.READ_BODY);
		map.remove("id");
		map.put("updateNumber", 1);
		reviews.add(map);
		return reviews;
	}
	
	@Api(order=500)
	@Path("/{requestId}/comments")
    @GET
    public Collection<PullRequestComment> getComments(@PathParam("requestId") Long requestId) {
		PullRequest pullRequest = pullRequestService.load(requestId);
    	if (!SecurityUtils.canReadCode(pullRequest.getProject())) 
			throw new UnauthorizedException();
    	return pullRequest.getComments();
    }
	
	@Api(order=550, description="Get published code comments of the pull request")
	@Path("/{requestId}/code-comments")
	@GET
	public Collection<CodeComment> getCodeComments(@PathParam("requestId") Long requestId) {
		PullRequest pullRequest = pullRequestService.load(requestId);
		if (!SecurityUtils.canReadCode(pullRequest.getProject()))
			throw new UnauthorizedException();
		return pullRequest.getVisibleCodeComments(null);
	}

	@Api(order=575, description="List the authenticated user's draft code comments and replies in publication order. "
			+ "A null replyId identifies a draft comment. Otherwise commentId identifies the parent thread.",
			exampleProvider="getDraftsExample")
	@Path("/{requestId}/drafts")
	@GET
	public List<CodeCommentDraft> getDrafts(@PathParam("requestId") Long requestId) {
		var request = getReadablePullRequest(requestId);
		return codeCommentService.queryDrafts(getDraftAuthor(), request);
	}

	private User getDraftAuthor() {
		var user = SecurityUtils.getUser();
		if (user == null)
			throw new UnauthenticatedException();
		return user;
	}

	@SuppressWarnings("unused")
	private static List<CodeCommentDraft> getDraftsExample() {
		return List.of(new CodeCommentDraft(1L, null), new CodeCommentDraft(1L, 2L));
	}

	@Api(order=600)
	@Path("/{requestId}/watches")
    @GET
    public Collection<PullRequestWatch> getWatches(@PathParam("requestId") Long requestId) {
		PullRequest pullRequest = pullRequestService.load(requestId);
    	if (!SecurityUtils.canReadCode(pullRequest.getProject())) 
			throw new UnauthorizedException();
    	return pullRequest.getWatches();
    }
	
	@Api(order=700, description="Updates are ordered from oldest to newest. Update numbers start at 1.",
			exampleProvider="getUpdatesExample")
	@Path("/{requestId}/updates")
	@GET
	public List<Map<String, Object>> getUpdates(@PathParam("requestId") Long requestId) {
		var updates = new ArrayList<Map<String, Object>>();
		var typeReference = new TypeReference<HashMap<String, Object>>() {};
		for (var update : getReadablePullRequest(requestId).getSortedUpdates()) {
			var map = objectMapper.convertValue(update, typeReference);
			map.remove("id");
			map.put("number", updates.size() + 1);
			updates.add(map);
		}
		return updates;
	}

	@SuppressWarnings("unused")
	private static List<Map<String, Object>> getUpdatesExample() {
		var map = ApiHelpUtils.getExampleMap(PullRequestUpdate.class, ValueInfo.Origin.READ_BODY);
		map.remove("id");
		map.put("number", 1);
		return List.of(map);
	}
	
	@Api(order=800)
	@Path("/{requestId}/current-builds")
    @GET
    public Collection<Build> getCurrentBuilds(@PathParam("requestId") Long requestId) {
		PullRequest pullRequest = pullRequestService.load(requestId);
    	if (!SecurityUtils.canReadCode(pullRequest.getProject())) 
			throw new UnauthorizedException();
    	return pullRequest.getCurrentBuilds();
    }
	
	@Api(order=900)
	@Path("/{requestId}/changes")
    @GET
    public Collection<PullRequestChange> getChanges(@PathParam("requestId") Long requestId) {
		PullRequest pullRequest = pullRequestService.load(requestId);
    	if (!SecurityUtils.canReadCode(pullRequest.getProject())) 
			throw new UnauthorizedException();
    	return pullRequest.getChanges();
    }
	
	@Api(order=1000)
	@Path("/{requestId}/fixed-issue-ids")
    @GET
    public Collection<Long> getFixedIssueIds(@PathParam("requestId") Long requestId) {
		PullRequest pullRequest = pullRequestService.load(requestId);
    	if (!SecurityUtils.canReadCode(pullRequest.getProject())) 
			throw new UnauthorizedException();
    	return pullRequest.getFixedIssueIds().stream().filter(it -> {
			var issue = issueService.get(it);
			return issue != null && SecurityUtils.canAccessIssue(issue);
		}).toList();
    }
	
	@Api(order=1100)
	@GET
    public List<PullRequest> queryPullRequests(
    		@QueryParam("query") @Api(description="Syntax of this query is the same as in <a href='/~pulls'>pull requests page</a>", example="to be reviewed by me") String query, 
    		@QueryParam("offset") @Api(example="0") int offset, 
    		@QueryParam("count") @Api(example="100") int count) {

		var subject = SecurityUtils.getSubject();
		if (!SecurityUtils.isAdministrator(subject) && count > RestConstants.MAX_PAGE_SIZE)
    		throw new NotAcceptableException("Count should not be greater than " + RestConstants.MAX_PAGE_SIZE);

		var parsedQuery = PullRequestQuery.parse(null, query, true);
    	
    	return pullRequestService.query(subject, null, parsedQuery, false, offset, count);
    }

	@Api(order=1200)
	@POST
    public Response createPullRequest(@NotNull PullRequestOpenData data) {
		User user = SecurityUtils.getUser();

		ProjectAndBranch target = new ProjectAndBranch(data.getTargetProjectId(), data.getTargetBranch());
		ProjectAndBranch source = new ProjectAndBranch(data.getSourceProjectId(), data.getSourceBranch());

		if (!SecurityUtils.canReadCode(target.getProject()) || !SecurityUtils.canReadCode(source.getProject()))
			throw new UnauthorizedException();
		SecurityUtils.checkWorkOnProject(target.getProject());

		PullRequest request = new PullRequest();
		request.setSubmitter(user);
		request.setTarget(target);
		request.setSource(source);
		request.setTitle(data.getTitle());
		request.setWorkInProgress(data.isWorkInProgress());
		request.setDescription(data.getDescription());
		if (data.getMergeStrategy() != null)
			request.setMergeStrategy(data.getMergeStrategy());

		if (data.getReviewerIds() != null) {
			for (Long reviewerId : data.getReviewerIds())
				pullRequestReviewService.addReviewer(user, request, userService.load(reviewerId));
		}

		if (data.getAssigneeIds() != null && !data.getAssigneeIds().isEmpty()) {
			for (Long assigneeId : data.getAssigneeIds()) {
				PullRequestAssignment assignment = new PullRequestAssignment();
				assignment.setRequest(request);
				var assignee = userService.load(assigneeId);
				if (!SecurityUtils.canWriteCode(request.getProject()))
					throw new NotAcceptableException("Assignee should have code write permission: " + assignee.getName());
				assignment.setUser(assignee);
				request.getAssignments().add(assignment);
			}
		}

		pullRequestService.open(request);

		return Response.ok(request.getId()).build();
    }
	
	@Api(order=1300)
	@Path("/{requestId}/title")
    @POST
    public Response setTitle(@PathParam("requestId") Long requestId, @NotEmpty String title) {
		PullRequest request = pullRequestService.load(requestId);
		var subject = SecurityUtils.getSubject();
		var user = SecurityUtils.getUser(subject);
    	if (!SecurityUtils.canModifyPullRequest(subject, request))
			throw new UnauthorizedException();
		pullRequestChangeService.changeTitle(user, request, title);
		return Response.ok().build();
    }
	
	@Api(order=1350)
	@Path("/{requestId}/work-in-progress")
	@POST
	public Response setWorkInProgress(@PathParam("requestId") Long requestId, boolean workInProgress) {
		PullRequest request = pullRequestService.load(requestId);
		var subject = SecurityUtils.getSubject();
		if (!SecurityUtils.canModifyPullRequest(subject, request))
			throw new UnauthorizedException();
		pullRequestChangeService.changeWorkInProgress(SecurityUtils.getUser(subject), request, workInProgress);
		return Response.ok().build();
	}

	@Api(order=1400)
	@Path("/{requestId}/description")
    @POST
    public Response setDescription(@PathParam("requestId") Long requestId, String description) {
		PullRequest request = pullRequestService.load(requestId);
		var subject = SecurityUtils.getSubject();
		var user = SecurityUtils.getUser(subject);
    	if (!SecurityUtils.canModifyPullRequest(subject, request))
			throw new UnauthorizedException();
		pullRequestChangeService.changeDescription(user, request, description);
		return Response.ok().build();
    }

	@Api(order=1410)
	@Path("/{requestId}/reviewers/{userId}")
	@POST
	public Response addReviewer(@PathParam("requestId") Long requestId, @PathParam("userId") Long userId) {		
		var request = pullRequestService.load(requestId);
		var subject = SecurityUtils.getSubject();
		if (!SecurityUtils.canModifyPullRequest(subject, request))
			throw new UnauthorizedException();

		pullRequestReviewService.addReviewer(SecurityUtils.getUser(subject), request, userService.load(userId));
		return Response.ok().build();
	}

	@Api(order=1425)
	@Path("/{requestId}/updates/{updateNumber}/approve")
	@POST
	public Response approve(@PathParam("requestId") Long requestId,
			@PathParam("updateNumber") @Api(description="One-based number of the reviewed update") int updateNumber,
			String note) {
		return review(requestId, updateNumber, true, note);
	}

	@Api(order=1450)
	@Path("/{requestId}/updates/{updateNumber}/request-for-changes")
	@POST
	public Response requestForChanges(@PathParam("requestId") Long requestId,
			@PathParam("updateNumber") @Api(description="One-based number of the reviewed update") int updateNumber,
			String note) {
		return review(requestId, updateNumber, false, note);
	}

	private Response review(Long requestId, int updateNumber, boolean approved, @Nullable String note) {
		var subject = SecurityUtils.getSubject();
		var reviewer = SecurityUtils.getUser(subject);
		if (reviewer == null)
			throw new UnauthorizedException();
		var request = getReadablePullRequest(requestId);
		var update = request.getUpdate(updateNumber);
		SecurityUtils.checkWorkOnProject(subject, request.getProject());
		pullRequestReviewService.submitDecision(reviewer, update, approved, () -> StringUtils.trimToNull(note));
		return Response.ok().build();
	}

	@Api(order=1460, description="Publish all of the authenticated user's draft code comments and replies on this "
			+ "pull request together with an optional review decision and note. Send {} to publish drafts alone.")
	@Path("/{requestId}/publish-drafts")
	@POST
	public Response publishDrafts(@PathParam("requestId") Long requestId,
			@NotNull @Valid PublishDraftsData data) {
		var request = getReadablePullRequest(requestId);
		var action = data.getAction();
		var updateNumber = data.getUpdateNumber();
		if (action != PublishAction.PUBLISH && updateNumber == null)
			throw new NotAcceptableException("Update number is required for a review decision");
		var update = action == PublishAction.PUBLISH ? request.getLatestUpdate() : request.getUpdate(updateNumber);
		var author = getDraftAuthor();
		var drafts = codeCommentService.queryDrafts(author, request);
		if (drafts.isEmpty())
			throw new NotAcceptableException("No drafts to publish");
		SecurityUtils.checkWorkOnProject(request.getProject());
		codeCommentService.publishDrafts(author, update, drafts, action, StringUtils.trimToNull(data.getNote()));
		return Response.ok().build();
	}

	@Api(order=1475)
	@Path("/{requestId}/reviewers/{userId}")
	@DELETE
	public Response removeReviewer(@PathParam("requestId") Long requestId, @PathParam("userId") Long userId) {		
		var request = pullRequestService.load(requestId);
		var user = userService.load(userId);

		var subject = SecurityUtils.getSubject();
		
		if (!SecurityUtils.canModifyPullRequest(subject, request))
			throw new UnauthorizedException();

		pullRequestReviewService.reconcile(SecurityUtils.getUser(subject), request, List.of(user));

		return Response.ok().build();	
	}

	@Api(order=1480)
	@Path("/{requestId}/assignees/{userId}")
	@POST
	public Response addAssignee(@PathParam("requestId") Long requestId, @PathParam("userId") Long userId) {
		var request = pullRequestService.load(requestId);
		var user = userService.load(userId);

		if (!SecurityUtils.canModifyPullRequest(request))
			throw new UnauthorizedException();

		if (!SecurityUtils.canWriteCode(user.asSubject(), request.getProject()))
			throw new NotAcceptableException("Assignee needs to have write code permission to the project");

		if (request.getAssignees().contains(user))
			return Response.ok().build();

		var assignment = new PullRequestAssignment();
		assignment.setRequest(request);
		assignment.setUser(user);
		pullRequestAssignmentService.create(assignment);

		return Response.ok().build();
	}

	@Api(order=1490)
	@Path("/{requestId}/assignees/{userId}")
	@DELETE
	public Response removeAssignee(@PathParam("requestId") Long requestId, @PathParam("userId") Long userId) {
		var request = pullRequestService.load(requestId);
		var user = userService.load(userId);

		if (!SecurityUtils.canModifyPullRequest(request))
			throw new UnauthorizedException();

		var assignment = request.getAssignments().stream()
				.filter(it -> it.getUser().equals(user))
				.findFirst()
				.orElse(null);
		if (assignment != null)
			pullRequestAssignmentService.delete(assignment);

		return Response.ok().build();
	}
	
	@Api(order=1500)
	@Path("/{requestId}/merge-strategy")
    @POST
    public Response setMergeStrategy(@PathParam("requestId") Long requestId, @NotNull MergeStrategy mergeStrategy) {
		PullRequest request = pullRequestService.load(requestId);
		var subject = SecurityUtils.getSubject();
		var user = SecurityUtils.getUser(subject);
    	if (!SecurityUtils.canModifyPullRequest(subject, request))
			throw new UnauthorizedException();
		if (!request.isOpen())
			throw new NotAcceptableException("Pull request is closed");
		pullRequestChangeService.changeMergeStrategy(user, request, mergeStrategy);
		return Response.ok().build();
    }
	
	@Api(order=1550)
	@Path("/{requestId}/auto-merge")
	@POST
	public Response setAutoMerge(@PathParam("requestId") Long requestId, @NotNull AutoMergeData data) {
		var subject = SecurityUtils.getSubject();
		PullRequest request = pullRequestService.load(requestId);
		if (!SecurityUtils.canModifyPullRequest(subject, request) || !SecurityUtils.canWriteCode(subject, request.getProject()))
			throw new UnauthorizedException();
		if (!request.isOpen())
			throw new NotAcceptableException("Pull request is closed");

		pullRequestService.changeAutoMerge(SecurityUtils.getUser(subject), request, data.isEnabled(), data.getCommitMessage());

		return Response.ok().build();
	}
	
	@Api(order=1600)
	@Path("/{requestId}/reopen")
    @POST
    public Response reopenPullRequest(@PathParam("requestId") Long requestId, String note) {
		PullRequest request = pullRequestService.load(requestId);
		var subject = SecurityUtils.getSubject();
		var user = SecurityUtils.getUser(subject);
    	if (!SecurityUtils.canModifyPullRequest(subject, request))
			throw new UnauthorizedException();
    	
		pullRequestService.reopen(user, request, note);
		return Response.ok().build();
    }
	
	@Api(order=1700)
	@Path("/{requestId}/discard")
    @POST
    public Response discardPullRequest(@PathParam("requestId") Long requestId, String note) {
		PullRequest request = pullRequestService.load(requestId);
		var subject = SecurityUtils.getSubject();
		var user = SecurityUtils.getUser(subject);
    	if (!SecurityUtils.canModifyPullRequest(subject, request))
			throw new UnauthorizedException();
    	
		pullRequestService.discard(user, request, note);
		return Response.ok().build();
    }
	
	@Api(order=1800, description="Merge the pull request only if the reviewed merge plan still matches. "
			+ "If any surviving stack branches could not be rebased, "
			+ "the successful response includes their errors in <code>rebaseErrors</code>.")
	@Path("/{requestId}/merge")
	@POST
	public Response mergePullRequest(@PathParam("requestId") Long requestId,
			@QueryParam("mergePlanToken") @NotEmpty
			@Api(description="The mergePlanToken saved from GET /pulls/{requestId}") String mergePlanToken,
			String note) {
		var request = pullRequestService.load(requestId);
		var subject = SecurityUtils.getSubject();
		if (!SecurityUtils.canWriteCode(subject, request.getProject()))
			throw new UnauthorizedException();
		var rebaseErrors = pullRequestService.merge(SecurityUtils.getUser(subject), request, note, mergePlanToken, null);
		return rebaseErrors.isEmpty() ? Response.ok().build() : Response.ok(Map.of("rebaseErrors",
				rebaseErrors.stream().map(PullRequestService.StackRebaseOutcome::describeFailure).toList())).build();
	}
	
	@Api(order=1900)
	@Path("/{requestId}/delete-source-branch")
    @POST
    public Response deleteSourceBranch(@PathParam("requestId") Long requestId, String note) {
		PullRequest request = pullRequestService.load(requestId);
		var subject = SecurityUtils.getSubject();
		var user = SecurityUtils.getUser(subject);
		if (!SecurityUtils.canModifyPullRequest(subject, request) 
				|| !SecurityUtils.canDeleteBranch(subject, request.getSourceProject(), request.getSourceBranch())) {
			throw new UnauthorizedException();
		}
				
		pullRequestService.deleteSourceBranch(user, request, note);
		return Response.ok().build();
    }
	
	@Api(order=2000)
	@Path("/{requestId}/restore-source-branch")
    @POST
    public Response restoreSourceBranch(@PathParam("requestId") Long requestId, String note) {
		PullRequest request = pullRequestService.load(requestId);
		var subject = SecurityUtils.getSubject();
		var user = SecurityUtils.getUser(subject);
		if (!SecurityUtils.canModifyPullRequest(subject, request) || 
				!SecurityUtils.canWriteCode(subject, request.getSourceProject())) {
			throw new UnauthorizedException();
		}
		
		pullRequestService.restoreSourceBranch(user, request, note);
		return Response.ok().build();
    }

	@Api(order=2050, example = "/~downloads/projects/1/attachments/6a5a1a20-c8c0-44a5-a1bb-8a3d2a830094/attachment.txt", 
			description = "Upload attachment to pull request and get attachment url via response. This url can then be used in pull request description or comment")
	@Path("/{requestId}/attachments/{preferredAttachmentName}")
    @POST
	@Consumes(MediaType.APPLICATION_OCTET_STREAM)
    public String uploadAttachment(@PathParam("requestId") Long requestId, @PathParam("preferredAttachmentName") String preferredAttachmentName, InputStream input) {
		PullRequest request = pullRequestService.load(requestId);
    	if (!SecurityUtils.canModifyPullRequest(request))
			throw new UnauthorizedException();
			
		var attachmentName = attachmentService.saveAttachment(request.getProject().getId(), request.getUUID(), preferredAttachmentName, input);
		var url = urlService.urlForAttachment(request.getProject(), request.getUUID(), attachmentName, false);
		return url;
    }
	
	@Api(order=2100)
	@Path("/{requestId}")
    @DELETE
    public Response deletePullRequest(@PathParam("requestId") Long requestId) {
    	PullRequest pullRequest = pullRequestService.load(requestId);
    	if (!SecurityUtils.canManagePullRequests(pullRequest.getProject()))
			throw new UnauthorizedException();
		var oldAuditContent = VersionedXmlDoc.fromBean(pullRequest).toXML();
		pullRequestService.delete(pullRequest);
		auditService.audit(pullRequest.getProject(), "deleted pull request via RESTful API", oldAuditContent, null);
    	return Response.ok().build();
    }
	
	public static class PublishDraftsData implements Serializable {

		@Serial
		private static final long serialVersionUID = 1L;

		@Api(description="PUBLISH (default), APPROVE or REQUEST_CHANGES", exampleProvider="getActionExample")
		private PublishAction action = PublishAction.PUBLISH;

		@Api(description="One-based number of the reviewed update. Required for APPROVE and REQUEST_CHANGES. "
				+ "The reviewed update must still be the latest.")
		private Integer updateNumber;

		private String note;

		@SuppressWarnings("unused")
		private static PublishAction getActionExample() {
			return PublishAction.PUBLISH;
		}

		@NotNull
		public PublishAction getAction() {
			return action;
		}

		public void setAction(PublishAction action) {
			this.action = action;
		}

		public Integer getUpdateNumber() {
			return updateNumber;
		}

		public void setUpdateNumber(Integer updateNumber) {
			this.updateNumber = updateNumber;
		}

		@Size(max=PullRequestComment.MAX_CONTENT_LEN)
		public String getNote() {
			return note;
		}

		public void setNote(String note) {
			this.note = note;
		}
	}

	@EntityCreate(PullRequest.class)
	public static class PullRequestOpenData implements Serializable {

		@Serial
		private static final long serialVersionUID = 1L;

		private Long targetProjectId;
		
		private Long sourceProjectId;
		
		private String targetBranch;
		
		private String sourceBranch;
		
		private String title;

		private boolean workInProgress;
		
		private String description;
		
		private MergeStrategy mergeStrategy = MergeStrategy.CREATE_MERGE_COMMIT;
		
		private Collection<Long> reviewerIds = new ArrayList<>();
		
		private Collection<Long> assigneeIds = new ArrayList<>();

		@NotNull
		public Long getTargetProjectId() {
			return targetProjectId;
		}

		public void setTargetProjectId(Long targetProjectId) {
			this.targetProjectId = targetProjectId;
		}

		@NotNull
		public Long getSourceProjectId() {
			return sourceProjectId;
		}

		public void setSourceProjectId(Long sourceProjectId) {
			this.sourceProjectId = sourceProjectId;
		}

		@NotNull
		public String getTargetBranch() {
			return targetBranch;
		}

		public void setTargetBranch(String targetBranch) {
			this.targetBranch = targetBranch;
		}

		@NotNull
		public String getSourceBranch() {
			return sourceBranch;
		}

		public void setSourceBranch(String sourceBranch) {
			this.sourceBranch = sourceBranch;
		}

		@NotEmpty
		public String getTitle() {
			return title;
		}

		public void setTitle(String title) {
			this.title = title;
		}

		public boolean isWorkInProgress() {
			return workInProgress;
		}

		public void setWorkInProgress(boolean workInProgress) {
			this.workInProgress = workInProgress;
		}

		public String getDescription() {
			return description;
		}

		public void setDescription(String description) {
			this.description = description;
		}

		public MergeStrategy getMergeStrategy() {
			return mergeStrategy;
		}

		public void setMergeStrategy(MergeStrategy mergeStrategy) {
			this.mergeStrategy = mergeStrategy;
		}

		@NotNull
		public Collection<Long> getReviewerIds() {
			return reviewerIds;
		}

		public void setReviewerIds(Collection<Long> reviewerIds) {
			this.reviewerIds = reviewerIds;
		}

		@NotNull
		public Collection<Long> getAssigneeIds() {
			return assigneeIds;
		}

		public void setAssigneeIds(Collection<Long> assigneeIds) {
			this.assigneeIds = assigneeIds;
		}

	}
	
	public static class AutoMergeData implements Serializable {
		
		private boolean enabled;
		
		@Api(description="Preset commit message for auto merge. Leave empty to use default commit message")
		private String commitMessage;

		public boolean isEnabled() {
			return enabled;
		}

		public void setEnabled(boolean enabled) {
			this.enabled = enabled;
		}

		@Nullable
		public String getCommitMessage() {
			return commitMessage;
		}

		public void setCommitMessage(String commitMessage) {
			this.commitMessage = commitMessage;
		}
	}
	
}
