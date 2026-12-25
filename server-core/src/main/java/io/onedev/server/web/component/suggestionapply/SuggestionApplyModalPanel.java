package io.onedev.server.web.component.suggestionapply;

import io.onedev.commons.utils.ExceptionUtils;
import io.onedev.server.git.BlobEdits;
import io.onedev.server.git.GitUtils;
import io.onedev.server.git.exception.ObsoleteCommitException;
import io.onedev.server.git.service.GitService;
import io.onedev.server.model.CodeComment;
import io.onedev.server.model.support.Mark;
import io.onedev.server.security.SecurityUtils;
import io.onedev.server.service.CodeCommentService;
import io.onedev.server.util.ProjectAndRevision;
import io.onedev.server.web.component.beaneditmodal.BeanEditModalPanel;
import io.onedev.server.web.component.markdown.OutdatedSuggestionException;
import io.onedev.server.web.page.project.compare.RevisionComparePage;
import io.onedev.server.web.page.project.pullrequests.detail.changes.PullRequestChangesPage;
import jakarta.inject.Inject;
import org.apache.wicket.Session;
import org.apache.wicket.ajax.AjaxRequestTarget;
import org.apache.wicket.core.request.handler.IPartialPageRequestHandler;
import org.eclipse.jgit.lib.ObjectId;

import java.util.List;

public abstract class SuggestionApplyModalPanel extends BeanEditModalPanel<SuggestionApplyBean> {

	@Inject
	private GitService gitService;

	@Inject
	private CodeCommentService codeCommentService;

	public SuggestionApplyModalPanel(IPartialPageRequestHandler handler, SuggestionApplyBean bean) {
		super(handler, bean);
	}

	@Override
	protected boolean isDirtyAware() {
		return false;
	}

	@Override
	protected String onSave(AjaxRequestTarget target, SuggestionApplyBean bean) {
		CodeComment comment = getComment();
		BlobEdits blobEdits = new BlobEdits();
		
		String branch = bean.getBranch();
		
		var changesPage = getPage() instanceof PullRequestChangesPage page ? page : null;
		var project = changesPage != null ? changesPage.getPullRequest().getSourceProject() : comment.getProject();
		Mark mark = comment.getMark();
		if (SecurityUtils.canModifyFile(project, branch, mark.getPath())) {
			ObjectId commitId = project.getObjectId(branch, true);
			try {
				blobEdits.applySuggestion(project, mark, getSuggestion(), commitId);
				String commitMessage = bean.getCommitMessage();
				
				ObjectId newCommitId = gitService.commit(
						project, blobEdits, GitUtils.branch2ref(branch), 
						commitId, commitId, SecurityUtils.getAuthUser().asPerson(), 
						commitMessage, false);
				project.cacheObjectId(branch, newCommitId);
				
				codeCommentService.changeStatus(comment, SecurityUtils.getAuthUser(), true);

				if (changesPage != null) {
					PullRequestChangesPage.State state = new PullRequestChangesPage.State();
					state.sinceUpdateNumber = changesPage.getState().untilUpdateNumber;
					state.createdCommitHash = newCommitId.name();
					state.commentId = comment.getId();
					setResponsePage(
							PullRequestChangesPage.class, 
							PullRequestChangesPage.paramsOf(changesPage.getPullRequest(), state));
				} else {
					RevisionComparePage.State state = new RevisionComparePage.State();
					state.leftSide = new ProjectAndRevision(project, mark.getCommitHash());
					state.rightSide = new ProjectAndRevision(project, newCommitId.name());
					state.tabPanel = RevisionComparePage.TabPanel.FILE_CHANGES;
					state.commentId = getComment().getId();
					setResponsePage(
							RevisionComparePage.class, 
							RevisionComparePage.paramsOf(project, state));
				}
			} catch (Exception e) {
				ObsoleteCommitException obsoleteCommitException = 
						ExceptionUtils.find(e, ObsoleteCommitException.class);
				OutdatedSuggestionException outdatedSuggestionException = 
						ExceptionUtils.find(e, OutdatedSuggestionException.class);
				if (obsoleteCommitException != null) {
					Session.get().error("Branch was updated by some others just now, please try again");
				} else if (outdatedSuggestionException  != null) {
					Session.get().error(outdatedSuggestionException.getMessage());
					close();
				} else {
					throw ExceptionUtils.unchecked(e);
				}
			}
		} else {
			Session.get().error("Suggestion apply disallowed by branch protection rule");
			close();
		}		
		return null;
	}
	
	protected abstract CodeComment getComment();
	
	protected abstract List<String> getSuggestion();
	
}
