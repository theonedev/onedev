package io.onedev.server.web.component.diff.blob;

import static io.onedev.server.util.diff.DiffUtils.MAX_LINE_LEN;
import static io.onedev.server.web.translation.Translation._T;
import static java.util.Objects.requireNonNull;

import java.text.MessageFormat;
import java.util.Set;

import jakarta.inject.Inject;

import org.apache.tika.mime.MediaType;
import org.apache.wicket.Component;
import org.apache.wicket.ajax.AjaxRequestTarget;
import org.apache.wicket.ajax.markup.html.AjaxLink;
import org.apache.wicket.behavior.AttributeAppender;
import org.apache.wicket.markup.head.CssHeaderItem;
import org.apache.wicket.markup.head.IHeaderResponse;
import org.apache.wicket.markup.html.WebMarkupContainer;
import org.apache.wicket.markup.html.basic.Label;
import org.apache.wicket.markup.html.link.Link;
import org.apache.wicket.markup.html.panel.Fragment;
import org.apache.wicket.markup.html.panel.Panel;
import org.apache.wicket.model.IModel;
import org.apache.wicket.request.mapper.parameter.PageParameters;
import org.eclipse.jgit.diff.DiffEntry.ChangeType;
import org.eclipse.jgit.lib.FileMode;
import org.jspecify.annotations.Nullable;

import io.onedev.server.git.Blob;
import io.onedev.server.git.BlobChange;
import io.onedev.server.git.BlobIdent;
import io.onedev.server.git.LfsObject;
import io.onedev.server.git.LfsPointer;
import io.onedev.server.model.CodeComment;
import io.onedev.server.model.PullRequest;
import io.onedev.server.security.SecurityUtils;
import io.onedev.server.util.diff.DiffUtils;
import io.onedev.server.web.component.diff.blob.text.BlobTextDiffPanel;
import io.onedev.server.web.component.diff.blob.title.BlobDiffTitle;
import io.onedev.server.web.component.diff.revision.DiffViewMode;
import io.onedev.server.web.component.diff.stat.DiffStatBar;
import io.onedev.server.web.component.link.ViewStateAwarePageLink;
import io.onedev.server.web.component.svg.SpriteImage;
import io.onedev.server.web.page.project.blob.ProjectBlobPage;
import io.onedev.server.web.page.project.blob.render.BlobRenderContext;
import io.onedev.server.web.util.DiffPlanarRange;
import io.onedev.server.web.util.EditParamsAware;

public abstract class BlobDiffPanel extends Panel {

	private static final String BODY_ID = "body";

	private final BlobChange change;

	private final DiffPlanarRange mark;

	private final boolean blame;

	private final DiffViewMode diffMode;

	private boolean reviewed;

	@Inject
	private Set<DiffRenderer> diffRenderers;

	public BlobDiffPanel(String id, BlobChange change, @Nullable DiffPlanarRange mark,
						 DiffViewMode diffMode, boolean blame) {
		super(id);

		this.change = change;
		this.mark = mark;
		this.blame = blame;
		this.diffMode = diffMode;
	}

	private Fragment newMessageFragment(String message, boolean warning) {
		Fragment fragment = new Fragment(BODY_ID, "messageFrag", this);
		if (warning)
			fragment.add(new SpriteImage("icon", "warning"));
		else
			fragment.add(new SpriteImage("icon", "info-circle"));
		fragment.add(new Label("message", message));
		fragment.add(AttributeAppender.append("class",
				"message p-3 d-flex align-items-center border border-top-0 rounded-bottom"));
		return fragment;
	}

	private Fragment newEmptyTextDiffMessage(Blob oldBlob, Blob newBlob, Blob.Text oldText, Blob.Text newText) {
		if (oldBlob.getBlobId().equals(newBlob.getBlobId()))
			return newMessageFragment(_T("Content is identical"), false);
		if (oldBlob.isPartial() || newBlob.isPartial())
			return newMessageFragment(_T("Unable to diff as the file is too large."), true);
		if (oldText.getContent().equals(newText.getContent())) {
			if (!oldText.getCharset().equals(newText.getCharset())) {
				return newMessageFragment(MessageFormat.format(
						_T("Detected encoding changed from {0} to {1}. The decoded text is identical."),
						oldText.getCharset().name(), newText.getCharset().name()), false);
			}
			return newMessageFragment(_T("File bytes changed. The decoded text is identical."), false);
		}

		var message = switch (change.getWhitespaceOption()) {
			case IGNORE_TRAILING -> _T("Content is identical with trailing whitespaces ignored");
			case IGNORE_LEADING -> _T("Content is identical with leading whitespaces ignored");
			case IGNORE_CHANGE -> _T("Content is identical with whitespace changes ignored");
			case IGNORE_ALL -> _T("Content is identical with all whitespaces ignored");
			case DO_NOT_IGNORE -> _T("Content is identical");
		};
		return newMessageFragment(message, false);
	}

	@Nullable
	protected PullRequest getPullRequest() {
		return null;
	}

	private void showBlob(Blob blob) {
		Component diffPanel = null;
		for (DiffRenderer renderer : diffRenderers) {
			if (blob.getLfsPointer() != null
					&& !new LfsObject(change.getProject().getId(), blob.getLfsPointer().getObjectId()).exists()) {
				diffPanel = newMessageFragment(_T("Storage file missing"), true);
				break;
			}
			MediaType mediaType = change.getProject().detectMediaType(blob.getIdent());
			diffPanel = renderer.render(BODY_ID, mediaType, change, diffMode);
			if (diffPanel != null)
				break;
		}

		if (diffPanel != null) {
			add(diffPanel);
		} else if (blob.getText() != null) {
			if (blob.getText().getLines().size() > DiffUtils.MAX_DIFF_SIZE) {
				add(newMessageFragment(_T("Unable to diff as the file is too large."), true));
			} else if (change.getDiffBlocks().isEmpty()) {
				if (change.getNewBlobIdent().path != null)
					add(newMessageFragment(_T("Empty file added."), false));
				else
					add(newMessageFragment(_T("Empty file removed."), false));
			} else {
				add(new BlobTextDiffPanel(BODY_ID, change, mark, diffMode, blame) {

					@Override
					protected PullRequest getPullRequest() {
						return BlobDiffPanel.this.getPullRequest();
					}

					@Override
					protected void onMark(AjaxRequestTarget target, DiffPlanarRange mark) {
						BlobDiffPanel.this.onMark(target, mark);
					}

					@Override
					protected String getMarkUrl(DiffPlanarRange mark) {
						return BlobDiffPanel.this.getMarkUrl(mark);
					}

					@Override
					public BlobAnnotationSupport getAnnotationSupport() {
						return BlobDiffPanel.this.getAnnotationSupport();
					}
				});
			}
		} else {
			add(newMessageFragment(_T("Binary file."), false));
		}
	}

	@Override
	protected void onInitialize() {
		super.onInitialize();

		add(new DiffStatBar("diffStat", change.getAdditions(), change.getDeletions()) {
			@Override
			protected void onConfigure() {
				super.onConfigure();
				setVisible(getDiffBody() instanceof BlobTextDiffPanel);
			}
		});
		add(new BlobDiffTitle("title", change));

		var reviewSupport = getReviewSupport();
		if (reviewSupport != null) {
			reviewed = reviewSupport.isReviewed();
			var toggleReviewedLink = new AjaxLink<Void>("toggleReviewed") {
				@Override
				public void onClick(AjaxRequestTarget target) {
					reviewed = !reviewed;
					reviewSupport.setReviewed(target, reviewed);
					target.add(this);
				}

			};
			toggleReviewedLink.add(new SpriteImage("icon", (IModel<String>) () -> reviewed ? "tick-box" : "square"));
			toggleReviewedLink.add(AttributeAppender.append("data-tippy-content", (IModel<String>) () -> reviewed ? _T("Set unreviewed") : _T("Set reviewed")));
			toggleReviewedLink.add(AttributeAppender.append("class", (IModel<String>) () -> reviewed ? "link-primary" : ""));
			add(toggleReviewedLink);
		} else {
			var toggleReviewedLink = new WebMarkupContainer("toggleReviewed");
			toggleReviewedLink.add(new WebMarkupContainer("icon"));
			toggleReviewedLink.setVisible(false);
			add(toggleReviewedLink);
		}
		ProjectBlobPage.State viewState = new ProjectBlobPage.State(change.getBlobIdent());

		viewState.requestId = PullRequest.idOf(getPullRequest());
		PageParameters params = ProjectBlobPage.paramsOf(change.getProject(), viewState);
		add(new ViewStateAwarePageLink<Void>("viewFile", ProjectBlobPage.class, params));

		if (change.getType() != ChangeType.DELETE && change.getNewBlob().getLfsPointer() == null) {
			var pullRequest = getPullRequest();
			if (pullRequest != null
					&& pullRequest.getSource() != null
					&& pullRequest.getSource().getObjectName(false) != null
					&& SecurityUtils.canModifyFile(pullRequest.getSourceProject(), pullRequest.getSourceBranch(), change.getPath())) {
				// we are in context of a pull request and pull request source branch exists, so
				// we edit in source branch instead
				Link<Void> editLink = new Link<>("editFile") {

                    @Override
                    public void onClick() {
						var pullRequest = requireNonNull(getPullRequest());
                        BlobIdent blobIdent = new BlobIdent(pullRequest.getSourceBranch(), change.getPath(),
                                FileMode.REGULAR_FILE.getBits());
                        ProjectBlobPage.State editState = new ProjectBlobPage.State(blobIdent);
                        editState.requestId = pullRequest.getId();
                        editState.mode = BlobRenderContext.Mode.EDIT;
                        editState.urlBeforeEdit = EditParamsAware.getUrlBeforeEdit(getPage());
                        editState.urlAfterEdit = EditParamsAware.getUrlAfterEdit(getPage());
                        PageParameters params = ProjectBlobPage.paramsOf(pullRequest.getSourceProject(), editState);
                        setResponsePage(ProjectBlobPage.class, params);
                    }

                };
				add(editLink);
			} else if (SecurityUtils.canModifyFile(change.getProject(), change.getBlobIdent().revision,
					change.getPath())
					&& change.getProject().getBranchRef(change.getBlobIdent().revision) != null) {
				// we are on a branch
				Link<Void> editLink = new Link<>("editFile") {

                    @Override
                    public void onClick() {
                        ProjectBlobPage.State editState = new ProjectBlobPage.State(change.getBlobIdent());
                        editState.mode = BlobRenderContext.Mode.EDIT;
                        editState.urlBeforeEdit = EditParamsAware.getUrlBeforeEdit(getPage());
                        editState.urlAfterEdit = EditParamsAware.getUrlAfterEdit(getPage());
                        PageParameters params = ProjectBlobPage.paramsOf(change.getProject(), editState);
                        setResponsePage(ProjectBlobPage.class, params);
                    }

                };
				editLink.add(AttributeAppender.replace("data-tippy-content",
						MessageFormat.format(_T("Edit on branch {0}"), change.getBlobIdent().revision)));
				add(editLink);
			} else {
				add(new WebMarkupContainer("editFile").setVisible(false));
			}
		} else {
			add(new WebMarkupContainer("editFile").setVisible(false));
		}

		if (change.getType() == ChangeType.ADD || change.getType() == ChangeType.COPY) {
			showBlob(change.getNewBlob());
		} else if (change.getType() == ChangeType.DELETE) {
			showBlob(change.getOldBlob());
		} else {
			var oldBlob = change.getOldBlob();
			var newBlob = change.getNewBlob();
			LfsPointer oldLfsPointer = oldBlob.getLfsPointer();
			LfsPointer newLfsPointer = newBlob.getLfsPointer();
			if (oldLfsPointer != null
					&& !new LfsObject(change.getProject().getId(), oldLfsPointer.getObjectId()).exists()
					|| newLfsPointer != null
							&& !new LfsObject(change.getProject().getId(), newLfsPointer.getObjectId()).exists()) {
				add(newMessageFragment(_T("Storage file missing"), true));
			} else {
				MediaType oldMediaType = change.getProject().detectMediaType(change.getOldBlobIdent());
				MediaType newMediaType = change.getProject().detectMediaType(change.getNewBlobIdent());

				Component diffPanel = null;

				if (oldMediaType.equals(newMediaType)) {
					for (DiffRenderer renderer : diffRenderers) {
						diffPanel = renderer.render(BODY_ID, newMediaType, change, diffMode);
						if (diffPanel != null)
							break;
					}
				}

				var oldText = oldBlob.getText();
				var newText = newBlob.getText();
				if (diffPanel != null) {
					add(diffPanel);
				} else if (oldBlob.getBlobId().equals(newBlob.getBlobId())
						&& !change.getOldBlobIdent().mode.equals(change.getNewBlobIdent().mode)) {
					add(newMessageFragment(_T("File mode changed. Content is identical."), false));
				} else if (oldText != null && newText != null) {
					if (oldText.getLines().size() + newText.getLines().size() > DiffUtils.MAX_DIFF_SIZE) {
						add(newMessageFragment(_T("Unable to diff as the file is too large."), true));
					} else if (oldText.getLines().stream().anyMatch(it -> it.length() > MAX_LINE_LEN)
							|| newText.getLines().stream().anyMatch(it -> it.length() > MAX_LINE_LEN)) {
						add(newMessageFragment(_T("Unable to diff as some line is too long."), true));
					} else if (change.getAdditions() + change.getDeletions() == 0) {
						add(newEmptyTextDiffMessage(oldBlob, newBlob, oldText, newText));
					} else {
						add(new BlobTextDiffPanel(BODY_ID, change, mark, diffMode, blame) {

							@Override
							protected PullRequest getPullRequest() {
								return BlobDiffPanel.this.getPullRequest();
							}

							@Override
							protected void onMark(AjaxRequestTarget target, DiffPlanarRange mark) {
								BlobDiffPanel.this.onMark(target, mark);
							}

							@Override
							protected String getMarkUrl(DiffPlanarRange mark) {
								return BlobDiffPanel.this.getMarkUrl(mark);
							}

							@Override
							public BlobAnnotationSupport getAnnotationSupport() {
								return BlobDiffPanel.this.getAnnotationSupport();
							}
						});
					}
				} else {
					add(newMessageFragment(_T("Binary file."), false));
				}
			}
		}
		add(AttributeAppender.append("class", "blob-diff"));

		setOutputMarkupId(true);
	}

	@Override
	public void renderHead(IHeaderResponse response) {
		super.renderHead(response);
		response.render(CssHeaderItem.forReference(new BlobDiffCssResourceReference()));
	}

	public void toggleBlame(AjaxRequestTarget target, boolean blame) {
		if (getDiffBody() instanceof BlobTextDiffPanel textDiff)
			textDiff.toggleBlame(target, blame);
	}

	public void onCommentDeleted(AjaxRequestTarget target) {
		Component body = getDiffBody();
		if (body instanceof BlobTextDiffPanel)
			((BlobTextDiffPanel) body).onCommentDeleted(target);
	}

	public void onCommentClosed(AjaxRequestTarget target) {
		Component body = getDiffBody();
		if (body instanceof BlobTextDiffPanel)
			((BlobTextDiffPanel) body).onCommentClosed(target);
	}

	public void onCommentAdded(AjaxRequestTarget target, CodeComment comment, DiffPlanarRange range) {
		Component body = getDiffBody();
		if (body instanceof BlobTextDiffPanel)
			((BlobTextDiffPanel) body).onCommentAdded(target, comment, range);
	}

	public void unmark(AjaxRequestTarget target) {
		Component body = getDiffBody();
		if (body instanceof BlobTextDiffPanel)
			((BlobTextDiffPanel) body).unmark(target);
	}

	private Component getDiffBody() {
		return get(BODY_ID);
	}

	@Nullable
	protected BlobDiffReviewSupport getReviewSupport() {
		return null;
	}

	@Nullable
	protected BlobAnnotationSupport getAnnotationSupport() {
		return null;
	}

	@Nullable
	protected abstract String getMarkUrl(DiffPlanarRange mark);

	protected abstract void onMark(AjaxRequestTarget target, DiffPlanarRange mark);
}
