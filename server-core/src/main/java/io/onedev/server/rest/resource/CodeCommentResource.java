package io.onedev.server.rest.resource;

import java.io.Serial;
import java.io.Serializable;
import java.util.Collection;
import java.util.List;

import io.onedev.server.model.*;
import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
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
import org.eclipse.jgit.lib.FileMode;
import org.eclipse.jgit.lib.ObjectId;
import org.jspecify.annotations.Nullable;

import io.onedev.server.data.migration.VersionedXmlDoc;
import io.onedev.server.git.BlobIdent;
import io.onedev.server.git.service.GitService;
import io.onedev.server.service.AuditService;
import io.onedev.server.service.CodeCommentService;
import io.onedev.server.service.ProjectService;
import io.onedev.server.service.PullRequestService;
import io.onedev.server.model.support.CompareContext;
import io.onedev.server.model.support.Mark;
import io.onedev.server.rest.annotation.Api;
import io.onedev.server.rest.annotation.EntityCreate;
import io.onedev.server.rest.resource.support.RestConstants;
import io.onedev.server.rest.resource.support.MarkData;
import io.onedev.server.rest.resource.support.CompareContextData;
import io.onedev.server.search.entity.codecomment.CodeCommentQuery;
import io.onedev.server.security.SecurityUtils;
import io.onedev.server.util.diff.DiffUtils;
import io.onedev.server.util.diff.WhitespaceOption;

@Path("/code-comments")
@Consumes(MediaType.APPLICATION_JSON)
@Produces(MediaType.APPLICATION_JSON)
@Singleton
public class CodeCommentResource {

	@Inject
	private CodeCommentService commentService;

	@Inject
	private AuditService auditService;

	@Inject
	private ProjectService projectService;

	@Inject
	private GitService gitService;

	@Inject
	private PullRequestService pullRequestService;

	@Api(order=100)
	@Path("/{commentId}")
	@GET
	public CodeComment getComment(@PathParam("commentId") Long commentId) {
		var comment = commentService.load(commentId);
		if (!SecurityUtils.canReadCode(comment.getProject()))
			throw new UnauthorizedException();
		return comment;
	}
	
	@Api(order=125, description="Get the comment position mapped to a commit using the same line mapping as the pull request UI. "
			+ "The file path is unchanged and trailing whitespace is ignored. Return status code 204 if the position cannot be mapped.")
	@Path("/{commentId}/mark")
	@GET
	@Nullable
	public Mark getMark(@PathParam("commentId") Long commentId,
			@QueryParam("commitHash") @Api(description="Optionally specify full hash of the commit to map the position to") String commitHash) {
		var comment = getComment(commentId);
		var project = comment.getProject();
		var mark = comment.getMark();
		if (commitHash != null) {
			var newBlobIdent = new BlobIdent(commitHash, mark.getPath(), FileMode.REGULAR_FILE.getBits());
			var newLines = project.readLines(newBlobIdent, WhitespaceOption.IGNORE_TRAILING, false);
			if (newLines == null)
				return null;
			var oldBlobIdent = new BlobIdent(mark.getCommitHash(), mark.getPath(), FileMode.REGULAR_FILE.getBits());
			var oldLines = project.readLines(oldBlobIdent, WhitespaceOption.IGNORE_TRAILING, true);
			if (oldLines == null)
				return null;
			var range = DiffUtils.mapRange(DiffUtils.mapLines(oldLines, newLines), mark.getRange());
			return range != null ? Mark.of(commitHash, mark.getPath(), range) : null;
		} else {
			return mark;
		}
	}

	@Api(order=150, description="Get published replies of a code comment")
	@Path("/{commentId}/replies")
	@GET
	public Collection<CodeCommentReply> getReplies(@PathParam("commentId") Long commentId) {
		return getComment(commentId).getVisibleReplies(null);
	}

	@Api(order=175, description="Query published code comments in a project")
	@GET
	public List<CodeComment> queryComments(
			@QueryParam("projectId") @NotNull Long projectId,
			@QueryParam("query") @Api(description="Syntax of this query is the same as in the project's code comments page", example="unresolved") String query,
			@QueryParam("offset") @Api(example="0") int offset,
			@QueryParam("count") @Api(example="100") int count) {
		var project = projectService.load(projectId);
		if (!SecurityUtils.canReadCode(project))
			throw new UnauthorizedException();
		var subject = SecurityUtils.getSubject();
		if (!SecurityUtils.isAdministrator(subject) && count > RestConstants.MAX_PAGE_SIZE)
			throw new NotAcceptableException("Count should not be greater than " + RestConstants.MAX_PAGE_SIZE);
		var parsedQuery = CodeCommentQuery.parse(project, query, true);
		return commentService.query(project, null, parsedQuery, offset, count);
	}

	@Api(order=200, description="Create a code comment as the authenticated user")
	@POST
	public Long createComment(@NotNull @Valid CodeCommentCreateData data) {
		var user = SecurityUtils.getUser();
		if (user == null)
			throw new UnauthenticatedException();
		var project = projectService.load(data.getProjectId());
		if (!SecurityUtils.canReadCode(project))
			throw new UnauthorizedException();
		SecurityUtils.checkWorkOnProject(project);

		var request = data.getRequestId() != null ? pullRequestService.load(data.getRequestId()) : null;
		if (data.isDraft() && request == null)
			throw new NotAcceptableException("Draft code comments require a pull request");
		if (request != null && !request.getProject().equals(project))
			throw new NotAcceptableException("Pull request must belong to the comment project");

		var mark = data.getMark().toMark();
		var contextData = data.getCompareContext();
		var context = new CompareContext();
		context.setOldCommitHash(contextData.getOldCommitHash());
		context.setNewCommitHash(contextData.getNewCommitHash());
		boolean fileView = context.getOldCommitHash().equals(context.getNewCommitHash());
		validateCommit(project, context.getNewCommitHash());
		if (fileView) {
			if (request != null && request.getUpdateNumber(context.getNewCommitHash()) == 0)
				throw new NotAcceptableException("File view commit must be a pull request update head");
		} else if (request == null || !context.getOldCommitHash().equals(ObjectId.zeroId().name())) {
			validateCommit(project, context.getOldCommitHash());
		}
		var comment = new CodeComment();
		comment.setRequest(request);
		comment.setCompareContext(context);
		var base = comment.getEffectiveComparisonBase();
		if (!mark.getCommitHash().equals(context.getNewCommitHash())) {
			if (base.synthetic())
				throw new NotAcceptableException("Cannot comment on the synthetic side of a comparison");
			if (!mark.getCommitHash().equals(base.commit().name()))
				throw new NotAcceptableException("Comment commit must be one of the comparison commits");
		}
		var range = mark.getRange();
		if (range.getFromRow() < 0 || range.getToRow() < range.getFromRow()
				|| range.getFromColumn() < -1 || range.getToColumn() < -1
				|| range.getTabWidth() <= 0
				|| range.getFromRow() == range.getToRow() && range.getToColumn() != -1
						&& range.getToColumn() < range.getFromColumn()) {
			throw new NotAcceptableException("Invalid comment range");
		}
		if (!fileView && !project.getChangedFiles(base.commit(), context.getNewCommitId()).contains(mark.getPath())) {
			throw new NotAcceptableException("File is unchanged in this comparison. "
					+ "Use the same commit hash for both commits to comment in the file view.");
		}
		var blob = project.getBlob(mark.getBlobIdent(), false);
		if (blob == null || blob.getText() == null)
			throw new NotAcceptableException("Comment path must refer to a text file at the specified commit");
		var lines = blob.getText().getLines();
		if (range.getToRow() >= lines.size())
			throw new NotAcceptableException("Comment range is outside the file");

		comment.setProject(project);
		comment.setUser(user);
		comment.setContent(data.getContent());
		comment.setDraft(data.isDraft());
		comment.setMark(mark);
		commentService.create(comment);
		return comment.getId();
	}

	private void validateCommit(Project project, String commitHash) {
		if (!ObjectId.isId(commitHash))
			throw new NotAcceptableException("A full commit hash is required");
		var commitId = ObjectId.fromString(commitHash);
		if (!gitService.hasObjects(project, commitId))
			throw new NotAcceptableException("Commit does not exist in the comment project: " + commitHash);
	}

	@Api(order=250, description="Update the content of an existing code comment")
	@Path("/{commentId}")
	@POST
	public Response updateComment(@PathParam("commentId") Long commentId,
			@NotBlank @Size(max=CodeComment.MAX_CONTENT_LEN) String content) {
		var comment = getComment(commentId);
		if (!SecurityUtils.canModifyOrDelete(comment))
			throw new UnauthorizedException();
		if (!comment.getContent().equals(content)) {
			comment.setContent(content);
			commentService.update(comment);
		}
		return Response.ok().build();
	}

	@Api(order=260, description="Resolve a code comment")
	@Path("/{commentId}/resolve")
	@POST
	public Response resolveComment(@PathParam("commentId") Long commentId) {
		return changeStatus(commentId, true);
	}

	@Api(order=270, description="Unresolve a code comment")
	@Path("/{commentId}/unresolve")
	@POST
	public Response unresolveComment(@PathParam("commentId") Long commentId) {
		return changeStatus(commentId, false);
	}

	private Response changeStatus(Long commentId, boolean resolved) {
		var comment = getComment(commentId);
		var subject = SecurityUtils.getSubject();
		if (!SecurityUtils.canChangeStatus(subject, comment))
			throw new UnauthorizedException();
		commentService.changeStatus(comment, SecurityUtils.getUser(subject), resolved);
		return Response.ok().build();
	}

	@Api(order=300)
	@Path("/{commentId}")
	@DELETE
	public Response deleteComment(@PathParam("commentId") Long commentId) {
		var comment = getComment(commentId);
		if (!SecurityUtils.canModifyOrDelete(comment))
			throw new UnauthorizedException();
		commentService.delete(comment);
		var oldAuditContent = VersionedXmlDoc.fromBean(comment).toXML();
		auditService.audit(comment.getProject(), "deleted code comment on file \"" + comment.getMark().getPath() + "\" via RESTful API", oldAuditContent, null);
		return Response.ok().build();
	}

	@EntityCreate(CodeComment.class)
	public static class CodeCommentCreateData implements Serializable {

		@Serial
		private static final long serialVersionUID = 1L;

		private Long projectId;

		@Api(description="Optional pull request id")
		private Long requestId;

		private String content;

		@Api(description="Set to true to save a draft. Requires requestId. Defaults to false.")
		private boolean draft;

		@Api(description="Code location: full commitHash, path, and range with zero-based fromRow, fromColumn, "
				+ "toRow and toColumn (end column exclusive). Range tabWidth defaults to 1")
		private MarkData mark;

		@Api(description="Comparison context with full old/new commit hashes. "
				+ "Trailing whitespace is ignored. "
				+ "Mark the new commit or the actual, non-synthetic left commit of the diff. "
				+ "If the commits differ, the file must have changed. "
				+ "For a file view, use the same hash for both commits and the mark. "
				+ "With a pull request, this must be an update head.")
		private CompareContextData compareContext;

		@NotNull
		public Long getProjectId() {
			return projectId;
		}

		public void setProjectId(Long projectId) {
			this.projectId = projectId;
		}

		public Long getRequestId() {
			return requestId;
		}

		public void setRequestId(Long requestId) {
			this.requestId = requestId;
		}

		@NotBlank
		@Size(max=CodeComment.MAX_CONTENT_LEN)
		public String getContent() {
			return content;
		}

		public void setContent(String content) {
			this.content = content;
		}

		public boolean isDraft() {
			return draft;
		}

		public void setDraft(boolean draft) {
			this.draft = draft;
		}

		@NotNull
		@Valid
		public MarkData getMark() {
			return mark;
		}

		public void setMark(MarkData mark) {
			this.mark = mark;
		}

		@NotNull
		@Valid
		public CompareContextData getCompareContext() {
			return compareContext;
		}

		public void setCompareContext(CompareContextData compareContext) {
			this.compareContext = compareContext;
		}
	}
}
