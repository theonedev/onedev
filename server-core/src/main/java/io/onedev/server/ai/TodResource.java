package io.onedev.server.ai;

import static jakarta.ws.rs.core.Response.Status.NOT_ACCEPTABLE;
import static org.apache.commons.lang3.StringUtils.isBlank;
import static org.apache.commons.lang3.StringUtils.trimToNull;
import static org.unbescape.html.HtmlEscape.escapeHtml5;

import java.io.IOException;
import java.io.Serializable;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.text.MessageFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import jakarta.persistence.EntityNotFoundException;
import jakarta.persistence.LockModeType;
import jakarta.validation.Valid;
import jakarta.validation.Validator;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.DefaultValue;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.NotAcceptableException;
import jakarta.ws.rs.NotFoundException;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.core.StreamingOutput;

import org.apache.shiro.authz.UnauthenticatedException;
import org.apache.shiro.authz.UnauthorizedException;
import org.eclipse.jgit.lib.ObjectId;
import org.jspecify.annotations.Nullable;

import com.google.common.base.Joiner;
import com.google.common.base.Splitter;
import com.google.common.base.Throwables;

import io.onedev.commons.utils.ExplicitException;
import io.onedev.commons.utils.StringUtils;
import io.onedev.server.OneDev;
import io.onedev.server.ServerConfig;
import io.onedev.server.SubscriptionService;
import io.onedev.server.buildspec.BuildSpec;
import io.onedev.server.codequality.BlobTarget;
import io.onedev.server.codequality.CodeProblem;
import io.onedev.server.codequality.ContainerTarget;
import io.onedev.server.codequality.GeneralTarget;
import io.onedev.server.codequality.ProblemReport;
import io.onedev.server.codequality.UnitTestReport;
import io.onedev.server.data.migration.VersionedYamlDoc;
import io.onedev.server.entityreference.BuildReference;
import io.onedev.server.entityreference.IssueReference;
import io.onedev.server.entityreference.PullRequestReference;
import io.onedev.server.exception.BadRequestException;
import io.onedev.server.exception.HttpResponseAwareException;
import io.onedev.server.exception.StaleRebaseScopeException;
import io.onedev.server.git.GitUtils;
import io.onedev.server.git.pullrequest.PullRequestRebase;
import io.onedev.server.git.service.GitService;
import io.onedev.server.job.JobAuthorizationContext;
import io.onedev.server.job.JobService;
import io.onedev.server.model.Build;
import io.onedev.server.model.Issue;
import io.onedev.server.model.IssueComment;
import io.onedev.server.model.IssueLink;
import io.onedev.server.model.IssueWork;
import io.onedev.server.model.Iteration;
import io.onedev.server.model.Project;
import io.onedev.server.model.PullRequest;
import io.onedev.server.model.PullRequestAssignment;
import io.onedev.server.model.PullRequestComment;
import io.onedev.server.model.User;
import io.onedev.server.model.support.administration.SystemSetting;
import io.onedev.server.model.support.code.BranchProtection;
import io.onedev.server.model.support.code.ConventionalCommitChecker;
import io.onedev.server.model.support.code.RegexpCommitChecker;
import io.onedev.server.model.support.issue.field.FieldUtils;
import io.onedev.server.model.support.issue.transitionspec.ManualSpec;
import io.onedev.server.model.support.pullrequest.MergeStrategy;
import io.onedev.server.model.support.pullrequest.PullRequestStack;
import io.onedev.server.persistence.TransactionService;
import io.onedev.server.rest.annotation.Api;
import io.onedev.server.rest.annotation.AuthenticatedBody;
import io.onedev.server.rest.resource.support.RestConstants;
import io.onedev.server.search.entity.EntityQuery;
import io.onedev.server.search.entity.build.BuildQuery;
import io.onedev.server.search.entity.issue.IssueQuery;
import io.onedev.server.search.entity.issue.IssueQueryParseOption;
import io.onedev.server.search.entity.project.ProjectQuery;
import io.onedev.server.search.entity.pullrequest.PullRequestQuery;
import io.onedev.server.security.SecurityUtils;
import io.onedev.server.service.BuildService;
import io.onedev.server.service.CodeCommentService;
import io.onedev.server.service.CodeCommentService.PublishAction;
import io.onedev.server.service.IssueChangeService;
import io.onedev.server.service.IssueCommentService;
import io.onedev.server.service.IssueLinkService;
import io.onedev.server.service.IssueService;
import io.onedev.server.service.IssueWorkService;
import io.onedev.server.service.IterationService;
import io.onedev.server.service.LabelSpecService;
import io.onedev.server.service.LinkSpecService;
import io.onedev.server.service.ProjectService;
import io.onedev.server.service.PullRequestAssignmentService;
import io.onedev.server.service.PullRequestChangeService;
import io.onedev.server.service.PullRequestCommentService;
import io.onedev.server.service.PullRequestLabelService;
import io.onedev.server.service.PullRequestReviewService;
import io.onedev.server.service.PullRequestService;
import io.onedev.server.service.PullRequestService.RebaseSelection;
import io.onedev.server.service.PullRequestService.StackRebasePlan;
import io.onedev.server.service.PullRequestService.StackRebaseScope;
import io.onedev.server.service.SettingService;
import io.onedev.server.service.UrlService;
import io.onedev.server.service.UserService;
import io.onedev.server.util.CodeCommentDraft;
import io.onedev.server.util.DateUtils;
import io.onedev.server.util.FileExtension;
import io.onedev.server.util.ProjectAndBranch;
import io.onedev.server.util.ProjectScope;
import io.onedev.server.util.ProjectScopedBranch;
import io.onedev.server.web.util.MimeUtils;

@Api(internal = true)
@Path("/tod")
@Consumes(MediaType.APPLICATION_JSON)
@Produces(MediaType.APPLICATION_JSON)
@Singleton
public class TodResource {

    @Inject
    private SettingService settingService;

    @Inject
    private UserService userService;
    
    @Inject
    private IssueService issueService;    
    
    @Inject
    private ProjectService projectService;

    @Inject
    private GitService gitService;

    @Inject
    private LinkSpecService linkSpecService;

    @Inject
    private IssueLinkService issueLinkService;

    @Inject
    private IssueCommentService issueCommentService;

    @Inject
    private IterationService iterationService;

    @Inject
    private IssueChangeService issueChangeService;

    @Inject
    private IssueWorkService issueWorkService;

    @Inject
    private SubscriptionService subscriptionService;

    @Inject
    private PullRequestService pullRequestService;

    @Inject
    private PullRequestChangeService pullRequestChangeService;

    @Inject
    private PullRequestAssignmentService pullRequestAssignmentService;

    @Inject
    private PullRequestReviewService pullRequestReviewService;

    @Inject
    private PullRequestLabelService pullRequestLabelService;

    @Inject
    private PullRequestCommentService pullRequestCommentService;

    @Inject
    private CodeCommentService codeCommentService;

    @Inject
    private TransactionService transactionService;

    @Inject
    private BuildService buildService;

    @Inject
    private JobService jobService;

    @Inject
    private LabelSpecService labelSpecService;

    @Inject
    private UrlService urlService;

    @Inject
    private Validator validator;

    @Inject
    private ServerConfig serverConfig;

	@Api(description = "Get tod version range compatible with this server")
	@Path("/check-version")
	@GET
	public VersionInfo checkVersion() {
        var versionInfo = new VersionInfo();
        versionInfo.serverVersion = OneDev.getInstance().getVersion();
        versionInfo.minRequiredTodVersion = "5.0.0";
        return versionInfo;
	}

    private Project getProject(String projectPath) {
        var project = projectService.findByPath(projectPath);
        if (project == null || !SecurityUtils.canAccessProject(project))
            throw new NotFoundException("Project not found or inaccessible: " + projectPath);
        return project;
    }

    private Map<String, Object> escapeFieldDescription(Map<String, Object> fieldProperties) {
        fieldProperties.put("description", escapeHtml5((String) fieldProperties.get("description")));
        return fieldProperties;
    }

    @Api(description = "Get commit message requirement")
    @Path("/get-commit-message-requirement")
    @GET
    @Nullable
    public String getCommitMessageRequirement(
                @QueryParam("project") @NotNull String projectPath, 
                @QueryParam("branch") @NotNull String branch) {
        var user = SecurityUtils.getUser();
        if (user == null)
            throw new UnauthenticatedException();

        var project = getProject(projectPath);
        if (!SecurityUtils.canWriteCode(project))
            throw new UnauthorizedException();
            
        return getCommitMessageRequirement(project.getBranchProtection(branch, user));
    }

    @Nullable
    private String getCommitMessageRequirement(BranchProtection branchProtection) {
        var requirementBuilder = new StringBuilder();
        if (branchProtection.getCommitMessageChecker() instanceof ConventionalCommitChecker checker) {
            requirementBuilder.append("Commit messages should use Conventional Commits format: ")
                    .append("<type>[optional (scope)][!]: <description>. Git revert messages are also allowed.");
            if (!checker.getCommitTypes().isEmpty()) {
                requirementBuilder.append("\nAllowed commit types: ")
                        .append(String.join(", ", checker.getCommitTypes()));
            }
            if (!checker.getCommitScopes().isEmpty()) {
                requirementBuilder.append("\nAllowed commit scopes: ")
                        .append(String.join(", ", checker.getCommitScopes()));
            }
            requirementBuilder.append("\nUse exactly one blank line between subject and body/footer.");
            if (checker.isCheckCommitMessageFooter()) {
                requirementBuilder.append("\nA footer is required");
                if (!checker.getCommitTypesForFooterCheck().isEmpty()) {
                    requirementBuilder.append(" for commit types: ")
                            .append(String.join(", ", checker.getCommitTypesForFooterCheck()));
                }
                requirementBuilder.append(". The footer should be the last line, preceded by exactly one blank line, ")
                        .append("and match Java regex: ")
                        .append(checker.getCommitMessageFooterPattern());
            }
        } else if (branchProtection.getCommitMessageChecker() instanceof RegexpCommitChecker checker) {
            requirementBuilder.append("Commit messages should match Java regex: ")
                    .append(checker.getPattern());
            if (checker.getExplanation() != null)
                requirementBuilder.append("\nExplanation: ").append(checker.getExplanation());
        }

        if (branchProtection.getMaxCommitMessageLineLength() != null) {
            if (requirementBuilder.length() != 0)
                requirementBuilder.append('\n');
            requirementBuilder.append("Each line must not exceed ")
                    .append(branchProtection.getMaxCommitMessageLineLength())
                    .append(" characters");
        }

        var fixSuggestion = settingService.getIssueSetting().getCommitMessageFixSetting().getFixSuggestion();
        if (requirementBuilder.length() != 0)
            requirementBuilder.append("\n\n");
        requirementBuilder.append(fixSuggestion);

        if (requirementBuilder.length() != 0)
            return requirementBuilder.toString();
        else
            return null;
    }

    @Path("/get-issue-query-description")
    @GET
    public String getIssueQueryDescription() {
        if (SecurityUtils.getUser() == null)
            throw new UnauthenticatedException();
        return escapeHtml5(QueryDescriptions.getIssueQueryDescription());
    }

    @Path("/get-build-query-description")
    @GET
    public String getBuildQueryDescription() {
        if (SecurityUtils.getUser() == null)
            throw new UnauthenticatedException();
        return escapeHtml5(QueryDescriptions.getBuildQueryDescription());
    }

    @Path("/get-pull-request-query-description")
    @GET
    public String getPullRequestQueryDescription() {
        if (SecurityUtils.getUser() == null)
            throw new UnauthenticatedException();
        return escapeHtml5(QueryDescriptions.getPullRequestQueryDescription());
    }

    @Path("/get-project-query-description")
    @GET
    public String getProjectQueryDescription() {
        if (SecurityUtils.getUser() == null)
            throw new UnauthenticatedException();
        return escapeHtml5(QueryDescriptions.getProjectQueryDescription());
    }

    @Path("/get-valid-issue-fields")
    @GET
    public Map<String, Object> getValidIssueFields(@QueryParam("project") String projectPath) {
        var subject = SecurityUtils.getSubject();
        if (SecurityUtils.getUser(subject) == null)
            throw new UnauthenticatedException();
        var issueFields = new LinkedHashMap<String, Object>();
        if (projectPath != null) {
            for (var field : IssueHelper.getIssueFieldProperties(subject, getProject(projectPath))) {
                var properties = escapeFieldDescription(field.properties());
                properties.put("requiredOnCreate", field.requiredOnCreate());
                issueFields.put(field.name(), properties);
            }
        } else {
            for (var field : settingService.getIssueSetting().getFieldSpecs()) {
                var paramName = IssueHelper.getParamName(field.getName());
                issueFields.put(paramName, escapeFieldDescription(IssueHelper.getFieldProperties(field)));
            }
        }
        return issueFields;
    }

    @Path("/get-valid-issue-links")
    @GET
    public List<String> getValidIssueLinks() {
        if (SecurityUtils.getUser() == null)
            throw new UnauthenticatedException();
        var linkNames = new ArrayList<String>();
        for (var linkSpec: linkSpecService.query()) {
            linkNames.add(linkSpec.getName());
            if (linkSpec.getOpposite() != null)
                linkNames.add(linkSpec.getOpposite().getName());
        }
        return linkNames;
    }

    @Path("/get-valid-labels")
    @GET
    public List<String> getValidLabels() {
        if (SecurityUtils.getUser() == null)
            throw new UnauthenticatedException();
        var labelNames = new ArrayList<String>();
        for (var labelSpec: labelSpecService.query()) 
            labelNames.add(labelSpec.getName());
        return labelNames;
    }

    @Path("/get-login-name")
    @GET
    public String getLoginName(@QueryParam("userName") String userName) {
        if (SecurityUtils.getUser() == null)
            throw new UnauthenticatedException();

        User user;                
        if (userName != null) {
            user = userService.findByName(userName);
            if (user == null)
                user = userService.findByFullName(userName);
            if (user == null) {
                var matchingUsers = new ArrayList<User>();
                var lowerCaseUserName = userName.toLowerCase();
                for (var eachUser: userService.query()) {
                    if (eachUser.getFullName() != null) {
                        if (Splitter.on(" ").trimResults().omitEmptyStrings().splitToList(eachUser.getFullName().toLowerCase()).contains(lowerCaseUserName)) {
                            matchingUsers.add(eachUser);
                        }
                    }
                }
                if (matchingUsers.size() == 1) {
                    user = matchingUsers.get(0);
                } else if (matchingUsers.size() > 1) {
                    throw new NotAcceptableException("Multiple users found: " + userName);
                }
            }
            if (user == null) 
                throw new NotFoundException("User not found: " + userName);
        } else {
            user = SecurityUtils.getUser();
        }
        return user.getName();
    }

    @Path("/get-unix-timestamp")
    @GET
    public long getUnixTimestamp(@QueryParam("dateTimeDescription") @NotNull String dateTimeDescription) {
        if (SecurityUtils.getUser() == null)
            throw new UnauthenticatedException();

        return DateUtils.parseRelaxed(dateTimeDescription).getTime();
    }
 
    @Path("/query-issues")
    @GET
    public List<Map<String, Object>> queryIssues(
                @QueryParam("project") String projectPath, 
                @QueryParam("query") String query, 
                @QueryParam("offset") int offset, 
                @QueryParam("count") int count) {
        var subject = SecurityUtils.getSubject();
        if (SecurityUtils.getUser(subject) == null)
            throw new UnauthenticatedException();

        var project = projectPath != null ? getProject(projectPath) : null;

        if (count > RestConstants.MAX_PAGE_SIZE)
            throw new NotAcceptableException("Count should not be greater than " + RestConstants.MAX_PAGE_SIZE);

        EntityQuery<Issue> parsedQuery;
        if (query != null) {
            var option = new IssueQueryParseOption();
            option.withCurrentUserCriteria(true);
            parsedQuery = IssueQuery.parse(project, query, option, true);
        } else {
            parsedQuery = new IssueQuery(null, new ArrayList<>());
        }

        var summaries = new ArrayList<Map<String, Object>>();
        var projectScope = project != null? new ProjectScope(project, true, false): null;
        for (var issue : issueService.query(subject, projectScope, parsedQuery, true, offset, count)) {
            var summary = IssueHelper.getSummary(issue);
            for (var entry: issue.getFieldInputs().entrySet()) {
                summary.put(entry.getKey(), entry.getValue().getMaskedValues());
            }
            summary.put("link", urlService.urlFor(issue, true));
            summaries.add(summary);
        }
        return summaries;
    }

    private Issue getIssue(String referenceString) {
        var issueReference = IssueReference.of(referenceString, null);
        var issue = issueService.find(issueReference.getProject(), issueReference.getNumber());
        if (issue != null) {
            if (!SecurityUtils.canAccessIssue(issue))
                throw new UnauthorizedException("No permission to access issue: " + referenceString);
            return issue;
        } else {
            throw new NotFoundException("Issue not found: " + referenceString);
        }
    }
    
    @Path("/get-issue")
    @GET
    public Map<String, Object> getIssueDetail(
                @QueryParam("reference") @NotNull String issueReference, 
                @QueryParam("forWrite") Boolean forWrite) {
        var subject = SecurityUtils.getSubject();
        if (SecurityUtils.getUser(subject) == null)
            throw new UnauthenticatedException();

        var issue = getIssue(issueReference);

        if (forWrite != null && forWrite &&!SecurityUtils.canWriteCode(issue.getProject()))
            throw new UnauthorizedException("No permission to write code in issue project");

        return IssueHelper.getDetail(issue);
    }

    @Path("/query-projects")
    @GET
    public List<Map<String, Object>> queryProjects(
                @QueryParam("query") String query,
                @QueryParam("offset") int offset,
                @QueryParam("count") int count) {
        var subject = SecurityUtils.getSubject();
        if (SecurityUtils.getUser(subject) == null)
            throw new UnauthenticatedException();

        if (count > RestConstants.MAX_PAGE_SIZE)
            throw new NotAcceptableException("Count should not be greater than " + RestConstants.MAX_PAGE_SIZE);

        var parsedQuery = ProjectQuery.parse(query);

        var summaries = new ArrayList<Map<String, Object>>();
        for (var project : projectService.query(subject, parsedQuery, true, offset, count))
            summaries.add(ProjectHelper.getSummary(project));
        return summaries;
    }

    @Path("/get-project")
    @GET
    @Nullable
    public Map<String, Object> getProjectDetail(@QueryParam("project") @NotNull String projectPath) {
        var subject = SecurityUtils.getSubject();
        if (SecurityUtils.getUser(subject) == null)
            throw new UnauthenticatedException();
        return ProjectHelper.getDetail(getProject(projectPath));
    }

    private @Nullable User getAiForComments() {
        var user = SecurityUtils.getUser();
        if (user == null)
            throw new UnauthenticatedException();
        return user.getType() == User.Type.AI ? user : null;
    }

    @Path("/get-issue-comments")
    @GET
    public List<Map<String, Object>> getIssueComments(
                @QueryParam("reference") @NotNull String issueReference) {
        var ai = getAiForComments();
        var issue = getIssue(issueReference);
        return IssueHelper.getComments(issue, ai);
    }

    @Path("/edit-issue-comment")
    @Consumes({MediaType.TEXT_PLAIN, MediaType.MULTIPART_FORM_DATA})
    @POST
    public Map<String, Object> editIssueComment(@QueryParam("commentId") @NotNull Long commentId, @NotNull TodPost post) {
        var user = SecurityUtils.getUser();
        if (user == null)
            throw new UnauthenticatedException();
        return transactionService.call(() -> {
            var comment = issueCommentService.load(commentId);
            transactionService.getSession().refresh(comment, LockModeType.PESSIMISTIC_WRITE);
            if (!SecurityUtils.canAccessIssue(comment.getIssue()) || !SecurityUtils.canModifyOrDelete(comment))
                throw new UnauthorizedException();
            var content = post.comment(comment.getIssue(), comment.getContent(), IssueComment.MAX_CONTENT_LEN);
            issueCommentService.update(user, comment, content);
            return Map.of("id", comment.getId(), "link", urlService.urlFor(comment, true));
        });
    }

    @Path("/add-issue-comment")
    @Consumes({MediaType.TEXT_PLAIN, MediaType.MULTIPART_FORM_DATA})
    @POST
    public Map<String, Object> addIssueComment(
                @QueryParam("reference") @NotNull String issueReference, 
                @NotNull TodPost post) {
        return transactionService.call(() -> {
            if (SecurityUtils.getUser() == null)
                throw new UnauthenticatedException();

            var issue = getIssue(issueReference);
            SecurityUtils.checkWorkOnProject(issue.getProject());
            var comment = new IssueComment();
            comment.setIssue(issue);
            comment.setContent(post.comment(issue, null, IssueComment.MAX_CONTENT_LEN));
            comment.setUser(SecurityUtils.getUser());
            comment.setDate(new Date());
            issueCommentService.create(comment);

            return Map.of("id", comment.getId(), "link", urlService.urlFor(comment, true));
        });
    }

    @Path("/create-issue")
    @Consumes({MediaType.APPLICATION_JSON, MediaType.MULTIPART_FORM_DATA})
    @POST
    public Map<String, Object> createIssue(
                @QueryParam("project") @NotNull String projectPath,
                @NotNull TodPost post) {
        return transactionService.call(() -> {
            var subject = SecurityUtils.getSubject();
            if (SecurityUtils.getUser(subject) == null)
                throw new UnauthenticatedException();

            var project = getProject(projectPath);
            Issue issue;
            try {
                var description = post.removeDescription();
                issue = IssueHelper.createIssue(subject, project, post.data,
                        it -> post.markdown(it, description, null, Issue.MAX_DESCRIPTION_LEN));
            } catch (ExplicitException e) {
                throw new NotAcceptableException(e.getMessage());
            }

            return IssueHelper.getIdentity(issue);
        });
    }

    @Path("/edit-issue")
    @Consumes({MediaType.APPLICATION_JSON, MediaType.MULTIPART_FORM_DATA})
    @POST
    public Map<String, Object> editIssue(
                @QueryParam("reference") @NotNull String issueReference, 
                @NotNull TodPost post) {
        return transactionService.call(() -> {
            var data = post.data;
            var subject = SecurityUtils.getSubject();
            var user = SecurityUtils.getUser(subject);

            if (user == null)
                throw new UnauthenticatedException();

            var issue = getIssue(issueReference);
            if (post.hasUploads())
                transactionService.getSession().refresh(issue, LockModeType.PESSIMISTIC_WRITE);

            var changeDescription = data.containsKey("description") || post.hasUploads();
            var previous = data.containsKey("description") ? null : issue.getDescription();
            var submitted = post.removeDescription();
            IssueHelper.normalizeData(data);

            var title = (String) data.remove("title");
            if (title != null) {
                if (!SecurityUtils.canModifyIssue(subject, issue))
                    throw new UnauthorizedException("No permission to update issue title");
                issueChangeService.changeTitle(user, issue, title);
            }

            if (changeDescription) {
                if (!SecurityUtils.canModifyIssue(subject, issue))
                    throw new UnauthorizedException("No permission to update issue description");
                var description = post.markdown(issue, submitted, previous, Issue.MAX_DESCRIPTION_LEN);
                issueChangeService.changeDescription(user, issue, description);
            }

            var confidential = (Boolean) data.remove("confidential");
            if (confidential != null) {
                if (!SecurityUtils.canModifyIssue(subject, issue))
                    throw new UnauthorizedException("No permission to update issue confidential");
                issueChangeService.changeConfidential(user, issue, confidential);
            }

            Integer ownEstimatedTime = (Integer) data.remove("ownEstimatedTime");
            if (ownEstimatedTime != null) {
                if (!subscriptionService.isSubscriptionActive())
                    throw new NotAcceptableException("An active subscription is required for this feature");
                if (!issue.getProject().isTimeTracking())
                    throw new NotAcceptableException("Time tracking needs to be enabled for the project");
                if (!SecurityUtils.canScheduleIssues(subject, issue.getProject()))
                    throw new UnauthorizedException("Issue schedule permission required to set own estimated time");
                issueChangeService.changeOwnEstimatedTime(user, issue, ownEstimatedTime*60);
            }

            @SuppressWarnings("unchecked")
            List<String> iterationNames = (List<String>) data.remove("iterations");
            if (iterationNames != null) {
                if (!SecurityUtils.canScheduleIssues(subject, issue.getProject()))
                    throw new UnauthorizedException("Issue schedule permission required to set iterations");
                var iterations = new ArrayList<Iteration>();
                for (var iterationName : iterationNames) {
                    var iteration = iterationService.findInHierarchy(issue.getProject(), iterationName);
                    if (iteration == null)
                        throw new NotFoundException("Iteration '" + iterationName + "' not found");
                    iterations.add(iteration);
                }
                issueChangeService.changeIterations(user, issue, iterations);
            }

            if (!data.isEmpty()) {
                if (!SecurityUtils.canEditIssueFields(subject, issue))
                    throw new UnauthorizedException("No permission to update issue fields");

                issueChangeService.changeFields(user, issue, FieldUtils.getFieldValues(subject, issue.getProject(), data));
            }

            return IssueHelper.getIdentity(issue);
        });
    }

    @Path("/change-issue-state")
    @POST
    public Map<String, Object> changeIssueState(
                @QueryParam("reference") @NotNull String issueReference, 
                @NotNull Map<String, Serializable> data) {
        var subject = SecurityUtils.getSubject();
        var user = SecurityUtils.getUser(subject);
        if (user == null)
            throw new UnauthenticatedException();

        var issue = getIssue(issueReference);
        IssueHelper.normalizeData(data);
        var state = (String) data.remove("state");
        if (state == null)
            throw new NotAcceptableException("State is required");
        var comment = (String) data.remove("comment");
        ManualSpec transition = issue.getProject().getManualSpec(subject, issue, state);
        if (transition == null) {
            var message = MessageFormat.format(
                "No applicable manual transition spec found for current user (issue: {0}, from state: {1}, to state: {2})",
                issue.getReference().toString(), issue.getState(), state);
            throw new NotAcceptableException(message);
        }

        var fieldValues = FieldUtils.getFieldValues(subject, issue.getProject(), data);
        issueChangeService.changeState(user, issue, state, fieldValues, transition.getPromptFields(),
                transition.getRemoveFields(), comment);
        return IssueHelper.getIdentity(issue);
    }

    @Path("/ensure-issue-branch") 
    @POST
    public String ensureIssueBranch(
                @QueryParam("reference") @NotNull String issueReference,
                @QueryParam("baseRevision") @Nullable String baseRevision) {
        return issueService.ensureBranch(SecurityUtils.getSubject(), getIssue(issueReference), baseRevision);
    }

    @Path("/link-issues")
    @GET
    public Map<String, Object> linkIssues(
                @QueryParam("sourceReference") @NotNull String sourceReference, 
                @QueryParam("linkName") @Nullable String linkName, 
                @QueryParam("targetReference") @NotNull String targetReference) {
        if (SecurityUtils.getUser() == null)
            throw new UnauthenticatedException();

        var sourceIssue = getIssue(sourceReference);
        var targetIssue = getIssue(targetReference);

        var linkSpec = linkSpecService.find(linkName);
        if (linkSpec == null)
            throw new NotFoundException("Link spec not found: " + linkName);
        if (!SecurityUtils.canEditIssueLink(sourceIssue.getProject(), linkSpec) 
                || !SecurityUtils.canEditIssueLink(targetIssue.getProject(), linkSpec)) {
            throw new UnauthorizedException("No permission to add specified link for specified issues");
        }
        
        var link = new IssueLink();
        link.setSpec(linkSpec);
        if (linkName.equals(linkSpec.getName())) {
            link.setSource(sourceIssue);
            link.setTarget(targetIssue);
        } else {
            link.setSource(targetIssue);
            link.setTarget(sourceIssue);
        }
        link.validate();
        issueLinkService.create(link);

        var linkMap = new HashMap<String, Object>();
        linkMap.put("source", link.getSource().getReference().toString());
        linkMap.put("target", link.getTarget().getReference().toString());
        linkMap.put("linkName", link.getSpec().getName());

        return linkMap;
    }

    @Path("/unlink-issues")
    @POST
    public Response unlinkIssues(
                @QueryParam("sourceReference") @NotNull String sourceReference,
                @QueryParam("linkName") @NotNull String linkName,
                @QueryParam("targetReference") @NotNull String targetReference) {
        if (SecurityUtils.getUser() == null)
            throw new UnauthenticatedException();

        var sourceIssue = getIssue(sourceReference);
        var targetIssue = getIssue(targetReference);

        var linkSpec = linkSpecService.find(linkName);
        if (linkSpec == null)
            throw new NotFoundException("Link spec not found: " + linkName);
        if (!SecurityUtils.canEditIssueLink(sourceIssue.getProject(), linkSpec)
                || !SecurityUtils.canEditIssueLink(targetIssue.getProject(), linkSpec)) {
            throw new UnauthorizedException("No permission to remove specified link for specified issues");
        }

        var link = sourceIssue.findIssueLinks(linkSpec, !linkName.equals(linkSpec.getName())).stream()
                .filter(it -> it.getLinked(sourceIssue).equals(targetIssue))
                .findFirst()
                .orElseThrow(() -> new NotFoundException("Specified issues are not linked via specified link spec"));
        issueLinkService.delete(link);

        return Response.ok().build();
    }

    @Path("/log-work")
    @Consumes(MediaType.TEXT_PLAIN)
    @POST
    public Map<String, Object> logWork(
                @QueryParam("reference") @NotNull String issueReference, 
                @QueryParam("spentHours") int spentHours, String comment) {
        if (SecurityUtils.getUser() == null)
            throw new UnauthenticatedException();

        var issue = getIssue(issueReference);

        if (!subscriptionService.isSubscriptionActive())
            throw new NotAcceptableException("An active subscription is required for this feature");
        if (!issue.getProject().isTimeTracking())
            throw new NotAcceptableException("Time tracking needs to be enabled for the project");
        if (!SecurityUtils.canAccessIssue(issue))
            throw new UnauthorizedException("No permission to access issue: " + issueReference);
        SecurityUtils.checkWorkOnProject(issue.getProject());

        var work = new IssueWork();
        work.setIssue(issue);
        work.setUser(SecurityUtils.getUser());
        work.setMinutes(spentHours * 60);
        work.setNote(trimToNull(comment));
        issueWorkService.createOrUpdate(work);

        return Map.of("id", work.getId(), "link", urlService.urlFor(issue, true) + "#" + work.getAnchor());
    }

    @Path("/query-pull-requests")
    @GET
    public List<Map<String, Object>> queryPullRequests(
                @QueryParam("project") String projectPath, 
                @QueryParam("query") String query, 
                @QueryParam("offset") int offset, 
                @QueryParam("count") int count) {
        var subject = SecurityUtils.getSubject();
        if (SecurityUtils.getUser(subject) == null)
            throw new UnauthenticatedException();

        var project = projectPath != null ? getProject(projectPath) : null;
        if (project != null && !SecurityUtils.canReadCode(subject, project))
            throw new UnauthorizedException("Code read permission required to query pull requests");

        if (count > RestConstants.MAX_PAGE_SIZE)
            throw new NotAcceptableException("Count should not be greater than " + RestConstants.MAX_PAGE_SIZE);

        EntityQuery<PullRequest> parsedQuery;
        if (query != null) 
            parsedQuery = PullRequestQuery.parse(project, query, true);
        else
            parsedQuery = new PullRequestQuery();

        var summaries = new ArrayList<Map<String, Object>>();
        for (var pullRequest : pullRequestService.query(subject, project, parsedQuery, false, offset, count)) {
            var summary = PullRequestHelper.getSummary(pullRequest);
            summary.put("link", urlService.urlFor(pullRequest, true));
            summaries.add(summary);
        }
        return summaries;
    }

    @Path("/query-builds")
    @GET
    public List<Map<String, Object>> queryBuilds(
                @QueryParam("project") String projectPath, 
                @QueryParam("query") String query, 
                @QueryParam("offset") int offset, 
                @QueryParam("count") int count) {
        var subject = SecurityUtils.getSubject();
        if (SecurityUtils.getUser(subject) == null)
            throw new UnauthenticatedException();

        var project = projectPath != null ? getProject(projectPath) : null;

        if (count > RestConstants.MAX_PAGE_SIZE)
            throw new NotAcceptableException("Count should not be greater than " + RestConstants.MAX_PAGE_SIZE);

        EntityQuery<Build> parsedQuery;
        if (query != null) 
            parsedQuery = BuildQuery.parse(project, query, true, true);
        else 
            parsedQuery = new BuildQuery();

        var summaries = new ArrayList<Map<String, Object>>();
        for (var build : buildService.query(subject, project, parsedQuery, false, offset, count)) {
            var summary = BuildHelper.getSummary(build);
            summary.put("link", urlService.urlFor(build, true));
            summaries.add(summary);
        }
        return summaries;
    }

    @Path("/get-build")
    @GET
    public Map<String, Object> getBuildDetail(
                @QueryParam("reference") @NotNull String buildReference) {
        if (SecurityUtils.getUser() == null)
            throw new UnauthenticatedException();

        var build = getBuild(buildReference);
        return BuildHelper.getDetail(build);
    }

    @Path("/cancel-build")
    @POST
    public Map<String, Object> cancelBuild(
                @QueryParam("reference") @NotNull String buildReference) {
        var subject = SecurityUtils.getSubject();
        if (SecurityUtils.getUser(subject) == null)
            throw new UnauthenticatedException();

        var build = getBuild(buildReference);
        if (!SecurityUtils.canRunJob(subject, build.getProject(), build.getJobName()))
            throw new UnauthorizedException();

        if (!build.isFinished())
            jobService.cancel(build);
        return BuildHelper.getIdentity(build);
    }

    @Path("/get-build-code-problems")
    @GET
    public List<Map<String, Object>> getBuildCodeProblems(
                @QueryParam("reference") @NotNull String buildReference, 
                @QueryParam("reportName") @NotNull String reportName, 
                @QueryParam("severityLevel") @NotNull CodeProblem.Severity severityLevel) {
        if (SecurityUtils.getUser() == null)
            throw new UnauthenticatedException();

        var build = getBuild(buildReference);

        if (!SecurityUtils.canAccessReport(build, reportName))
            throw new UnauthorizedException("No permission to access report: " + reportName);

        var report = ProblemReport.readFrom(build, reportName);
        if (report == null)
            throw new NotFoundException("Code problem report not found: " + reportName);

        var problems = new ArrayList<Map<String, Object>>();
        for (var problem: report.getProblems()) {
            if (problem.getSeverity().ordinal() <= severityLevel.ordinal()) {
                var problemMap = new HashMap<String, Object>();
                problemMap.put("severity", problem.getSeverity().name());
                problemMap.put("message", problem.getMessage());
                if (problem.getTarget() instanceof BlobTarget blobTarget) {
                    problemMap.put("file", blobTarget.getGroupKey().getName());
                    if (blobTarget.getLocation() != null) {
                        problemMap.put("beginLine", blobTarget.getLocation().getFromRow() + 1);
                        problemMap.put("endLine", blobTarget.getLocation().getToRow() + 1);
                    }
                } else if (problem.getTarget() instanceof ContainerTarget containerTarget) {
                    problemMap.put("target", containerTarget.getGroupKey().getName());
                    problemMap.put("platform", ((ContainerTarget.GroupKey) containerTarget.getGroupKey()).getPlatform());
                } else if (problem.getTarget() instanceof GeneralTarget generalTarget) {
                    problemMap.put("target", generalTarget.getGroupKey().getName());
                } else {
                    throw new ExplicitException("Unknown problem target type: " + problem.getTarget().getClass().getName());
                }
                problems.add(problemMap);
            }
        }
        return problems;
    }

    @Path("/get-build-unit-test-report")
    @GET
    public Response getBuildUnitTestReport(
                @QueryParam("reference") @NotNull String buildReference,
                @QueryParam("reportName") @NotNull String reportName,
                @QueryParam("artifactPath") String artifactPath) {
        if (SecurityUtils.getUser() == null)
            throw new UnauthenticatedException();

        var build = getBuild(buildReference);

        if (!SecurityUtils.canAccessReport(build, reportName))
            throw new UnauthorizedException("No permission to access report: " + reportName);
        if (artifactPath != null) {
            if (reportName.contains("..") || artifactPath.contains("..")
                    || !artifactPath.startsWith(UnitTestReport.ARTIFACTS + "/")) {
                throw new ExplicitException("Invalid artifact request path");
            }
            String mediaType;
            try {
                mediaType = MimeUtils.sanitize(Files.probeContentType(Paths.get(artifactPath)));
            } catch (IOException e) {
                throw new RuntimeException(e);
            }
            String fileName = StringUtils.substringAfterLast(artifactPath, "/");
            var projectId = build.getProject().getId();
            var buildNumber = build.getNumber();
            StreamingOutput streamingOutput = os -> UnitTestReport.downloadArtifact(
                    projectId, buildNumber, reportName, artifactPath, os);
            return Response.ok(streamingOutput, mediaType)
                    .header("X-Content-Type-Options", "nosniff")
                    .header("Content-Disposition", "attachment; filename=\""
                            + URLEncoder.encode(fileName, StandardCharsets.UTF_8) + "\"")
                    .build();
        } else {
            var report = UnitTestReport.readFrom(build, reportName);
            if (report != null) {
                var reportData = new HashMap<String, Object>();
                reportData.put("hasTestCaseDuration", report.hasTestCaseDuration());

                var testSuites = new ArrayList<Map<String, Object>>();
                for (var testSuite: report.getTestSuites()) {
                    var testSuiteData = new HashMap<String, Object>();
                    testSuiteData.put("name", testSuite.getName());
                    testSuiteData.put("status", testSuite.getStatus().name());
                    testSuiteData.put("duration", testSuite.getDuration());
                    testSuites.add(testSuiteData);
                }
                reportData.put("testSuites", testSuites);

                var testCases = new ArrayList<Map<String, Object>>();
                for (var testCase: report.getTestCases()) {
                    var testCaseData = new HashMap<String, Object>();
                    testCaseData.put("testSuite", testCase.getTestSuite().getName());
                    testCaseData.put("name", testCase.getName());
                    testCaseData.put("status", testCase.getStatus().name());
                    testCaseData.put("statusText", testCase.getStatusText());
                    testCaseData.put("duration", testCase.getDuration());
                    testCaseData.putAll(testCase.getDetailData());
                    testCases.add(testCaseData);
                }
                reportData.put("testCases", testCases);
                return Response.ok(reportData).build();
            }
            throw new NotFoundException("Unit test report not found: " + reportName);
        }
    }
    
    @Path("/get-previous-successful-similar-build")
    @GET
    public Map<String, Object> getPreviousSuccessfulSimilarBuild(
                @QueryParam("reference") @NotNull String buildReference) {
        if (SecurityUtils.getUser() == null)
            throw new UnauthenticatedException();

        var build = getBuild(buildReference);
                
        var foundBuild = buildService.findPreviousSuccessfulSimilar(build);
        if (foundBuild != null) 
            return BuildHelper.getDetail(foundBuild);
        else 
            throw new NotFoundException("Previous successful similar build not found");
    }

    @Path("/get-pull-request")
    @GET
    public Map<String, Object> getPullRequestDetail(
                @QueryParam("reference") @NotNull String pullRequestReference, 
                @QueryParam("forWrite") Boolean forWrite) {
        if (SecurityUtils.getUser() == null)
            throw new UnauthenticatedException();

        var pullRequest = getPullRequest(pullRequestReference);

        if (forWrite != null && forWrite) {
            if (pullRequest.getSourceProject() == null)
                throw new NotAcceptableException("Pull request source project no longer exists");

            if (!SecurityUtils.canWriteCode(pullRequest.getSourceProject()))            
                throw new UnauthorizedException("No permission to write code in pull request source project");
        }

        return PullRequestHelper.getDetail(pullRequest);
    }

    private PullRequestStack requireStack(PullRequest request, boolean allowStandalone) {
        if (!request.isOpen())
            throw new NotAcceptableException("Select an open pull request");
        if (!request.getProject().equals(request.getSourceProject()))
            throw new NotAcceptableException("Select a pull request within the same project");
        var stack = pullRequestService.getStack(request);
        if (!allowStandalone && !stack.hasErrors() && stack.trunk() == null) {
            if (!subscriptionService.isSubscriptionActive())
                throw new NotAcceptableException("Stacked pull requests are unavailable");
            throw new NotAcceptableException("The pull request is not rooted at a trunk branch");
        }
        return stack;
    }

    @Path("/get-pull-request-stack")
    @GET
    public Map<String, Object> getPullRequestStack(
                @QueryParam("reference") @NotNull String reference) {
        if (SecurityUtils.getUser() == null)
            throw new UnauthenticatedException();

        var request = getPullRequest(reference);
        return PullRequestHelper.getStackSnapshot(request, requireStack(request, false));
    }

    @Path("/get-pull-request-diff")
    @GET
    @Produces(MediaType.TEXT_PLAIN + "; charset=UTF-8")
    public String getPullRequestDiff(
                @QueryParam("reference") @NotNull String pullRequestReference,
                @QueryParam("sinceUpdate") @DefaultValue("0") int sinceUpdate,
                @QueryParam("untilUpdate") Integer untilUpdate,
                @QueryParam("forCodeReview") @DefaultValue("false") boolean forCodeReview) {
        if (SecurityUtils.getUser() == null)
            throw new UnauthenticatedException();

        var request = getPullRequest(pullRequestReference);
        var comparison = request.getUpdateComparison(sinceUpdate,
                untilUpdate != null ? untilUpdate : request.getUpdates().size());
        var project = request.getProject();
        return gitService.getPatch(project, comparison.base().commit(), ObjectId.fromString(comparison.newCommitHash()),
                forCodeReview ? project.findExcludedAiReviewFiles() : null);
    }

    @Path("/get-pull-request-comments")
    @GET
    public List<Map<String, Object>> getPullRequestComments(
                @QueryParam("reference") @NotNull String pullRequestReference) {
        var ai = getAiForComments();

        var pullRequest = getPullRequest(pullRequestReference);
                
        return PullRequestHelper.getComments(pullRequest, ai);
    }

    @Path("/get-pull-request-code-comments")
    @GET
    public List<Map<String, Object>> getPullRequestCodeComments(
                @QueryParam("reference") @NotNull String pullRequestReference) {
        var ai = getAiForComments();

        var pullRequest = getPullRequest(pullRequestReference);

        return PullRequestHelper.getCodeComments(pullRequest, ai);
    }

    @Path("/get-pull-request-drafts")
    @GET
    public List<Map<String, Object>> getPullRequestDrafts(
                @QueryParam("reference") @NotNull String pullRequestReference) {
        var user = SecurityUtils.getUser();
        if (user == null)
            throw new UnauthenticatedException();

        var request = getPullRequest(pullRequestReference);
        return codeCommentService.queryDrafts(user, request).stream().map(CodeCommentHelper::getDraftDetail).toList();
    }

    @Path("/get-pull-request-builds")
    @GET
    public List<Map<String, Object>> getPullRequestBuilds(
                @QueryParam("reference") @NotNull String pullRequestReference) {
        if (SecurityUtils.getUser() == null)
            throw new UnauthenticatedException();

        var pullRequest = getPullRequest(pullRequestReference);
        return PullRequestHelper.getBuilds(pullRequest);
    }

    private MergeStrategy getMergeStrategy(Project project, @Nullable String mergeStrategyName) {
        if (mergeStrategyName != null) {
            try {
                return MergeStrategy.valueOf(mergeStrategyName);
            } catch (IllegalArgumentException e) {
                throw new NotAcceptableException("Invalid merge strategy: " + mergeStrategyName);
            }
        } else {
            return project.findDefaultPullRequestMergeStrategy();
        }
    }

    @Path("/create-pull-request")
    @Consumes({MediaType.APPLICATION_JSON, MediaType.MULTIPART_FORM_DATA})
    @POST
    public Map<String, Object> createPullRequest(
                @QueryParam("targetProject") String targetProjectPath,
                @QueryParam("sourceProject") @NotNull String sourceProjectPath,
                @NotNull TodPost post) {
        return transactionService.call(() -> {
            var data = post.data;
            var description = post.removeDescription();
            normalizePullRequestData(data);

            var targetBranch = (String) data.remove("targetBranch");

            var sourceBranch = (String) data.remove("sourceBranch");
            if (sourceBranch == null)
                throw new NotAcceptableException("Source branch is required");

            var context = getPullRequestContext(targetProjectPath, sourceProjectPath,
                    targetBranch, sourceBranch);
            var request = context.newRequest();
            var targetProject = request.getTargetProject();
            SecurityUtils.checkWorkOnProject(targetProject);

            var mergeStrategyName = (String) data.remove("mergeStrategy");
            request.setMergeStrategy(getMergeStrategy(targetProject, mergeStrategyName));

            var title = (String) data.remove("title");
            if (title == null)
                throw new NotAcceptableException("Title is required");

            request.setTitle(title);

            var workInProgress = (Boolean) data.remove("workInProgress");
            if (workInProgress != null)
                request.setWorkInProgress(workInProgress);

            @SuppressWarnings("unchecked")
            var reviewerNames = (List<String>) data.remove("reviewers");
            if (reviewerNames != null) {
                for (var reviewerName : reviewerNames) {
                    User reviewer = userService.findByName(reviewerName);
                    if (reviewer == null)
                        throw new NotFoundException("Reviewer not found: " + reviewerName);
                    pullRequestReviewService.addReviewer(request.getSubmitter(), request, reviewer);
                }
            }

            @SuppressWarnings("unchecked")
            var assigneeNames = (List<String>) data.remove("assignees");
            if (assigneeNames != null) {
                for (var assigneeName : assigneeNames) {
                    User assignee = userService.findByName(assigneeName);
                    if (assignee == null)
                        throw new NotFoundException("Assignee not found: " + assigneeName);
                    PullRequestAssignment assignment = new PullRequestAssignment();
                    assignment.setRequest(request);
                    assignment.setUser(assignee);
                    request.getAssignments().add(assignment);
                }
            }

            request.setDescription(post.markdown(request, description, null, PullRequest.MAX_DESCRIPTION_LEN));
            pullRequestService.open(request);

            return PullRequestHelper.getIdentity(request);
        });
    }

    @Api(description = "Get pull request title and description requirement")
    @Path("/get-pull-request-title-and-description-requirement")
    @GET
    @Nullable
    public String getPullRequestTitleAndDescriptionRequirement(
                @QueryParam("targetProject") String targetProjectPath,
                @QueryParam("sourceProject") @NotNull String sourceProjectPath,
                @QueryParam("targetBranch") String targetBranch,
                @QueryParam("sourceBranch") @NotNull String sourceBranch) {
        var commitMessageRequirement = getPullRequestCommitMessageRequirement(
                targetProjectPath, sourceProjectPath, targetBranch, sourceBranch);
        if (commitMessageRequirement != null) {
            return String.format("""
                    Source branch commits of this pull request may be squashed into a single commit. \
                    And the single commit message will be constructed as:

                    <pull request title>
                    <blank line>
                    <pull request description, if any>

                    Write the title and description so the constructed commit message conforms to \
                    requirement below:

                    %s
                    """, commitMessageRequirement);
        }
        return null;
    }

    @Api(description = "Get pull request commit message requirement")
    @Path("/get-pull-request-commit-message-requirement")
    @GET
    @Nullable
    public String getPullRequestCommitMessageRequirement(
                @QueryParam("targetProject") String targetProjectPath,
                @QueryParam("sourceProject") @NotNull String sourceProjectPath,
                @QueryParam("targetBranch") String targetBranch,
                @QueryParam("sourceBranch") @NotNull String sourceBranch) {
        var context = getPullRequestContext(targetProjectPath, sourceProjectPath,
                targetBranch, sourceBranch);
        var request = pullRequestService.findOpen(context.target(), context.source());
        if (request == null)
            request = context.newRequest();
        return getCommitMessageRequirement(request.getBranchProtection());
    }

    private PullRequestContext getPullRequestContext(
                @Nullable String targetProjectPath, 
                String sourceProjectPath,
                @Nullable String targetBranch, 
                String sourceBranch) {
        var user = SecurityUtils.getUser();
        if (user == null)
            throw new UnauthenticatedException();
        
        var sourceProject = getProject(sourceProjectPath);
        if (!SecurityUtils.canReadCode(sourceProject))
            throw new UnauthorizedException("No permission to read code of source project: " + sourceProjectPath);

        Project targetProject;
        if (targetProjectPath != null) {
            targetProject = getProject(targetProjectPath);
        } else {
            targetProject = sourceProject.getForkedFrom();
            if (targetProject == null)
                targetProject = sourceProject;
        }

        if (!SecurityUtils.canReadCode(targetProject))
            throw new UnauthorizedException("No permission to read code of target project: " + targetProjectPath);

        if (targetBranch == null)
            targetBranch = targetProject.getDefaultBranch();
        if (targetBranch == null)
            throw new NotAcceptableException("No code in target project: " + targetProject.getPath());

        var target = new ProjectAndBranch(targetProject, targetBranch);
        var source = new ProjectAndBranch(sourceProject, sourceBranch);

        return new PullRequestContext(target, source, user);
    }

    private PullRequest getPullRequest(String referenceString) {
        var requestReference = PullRequestReference.of(referenceString, null);
        var request = pullRequestService.find(requestReference.getProject(), requestReference.getNumber());
        if (request != null) {
            if (!SecurityUtils.canReadCode(request.getProject()))
                throw new UnauthorizedException("No permission to access pull request: " + referenceString);
            return request;
        } else {
            throw new NotFoundException("Pull request not found: " + referenceString);
        }
    }

    @Path("/edit-pull-request")
    @Consumes({MediaType.APPLICATION_JSON, MediaType.MULTIPART_FORM_DATA})
    @POST
    @SuppressWarnings("unchecked")
    public Map<String, Object> editPullRequest(
                @QueryParam("reference") @NotNull String pullRequestReference,
                @NotNull TodPost post) {
        return transactionService.call(() -> {
            var data = post.data;
            var user = SecurityUtils.getUser();
            if (user == null)
                throw new UnauthenticatedException();

            var request = getPullRequest(pullRequestReference);

            if (!SecurityUtils.canModifyPullRequest(request))
                throw new UnauthorizedException("No permission to edit pull request: " + pullRequestReference);

            if (!Set.of("title", "description").containsAll(data.keySet()))
                pullRequestService.lockForUpdate(request);
            var changeDescription = data.containsKey("description") || post.hasUploads();
            var previous = data.containsKey("description") ? null : request.getDescription();
            var submitted = post.removeDescription();
            normalizePullRequestData(data);

            var title = (String) data.remove("title");
            if (title != null)
                pullRequestChangeService.changeTitle(user, request, title);

            var workInProgress = (Boolean) data.remove("workInProgress");
            if (workInProgress != null)
                pullRequestChangeService.changeWorkInProgress(user, request, workInProgress);

            if (changeDescription) {
                var description = post.markdown(request, submitted, previous, PullRequest.MAX_DESCRIPTION_LEN);
                pullRequestChangeService.changeDescription(user, request, description);
            }

            var labelNames = (List<String>) data.remove("labels");
            if (labelNames != null) {
                try {
                    pullRequestLabelService.sync(request, labelNames);
                } catch (EntityNotFoundException e) {
                    throw new NotFoundException(e.getMessage());
                }
            }

            var mergeStrategyName = (String) data.remove("mergeStrategy");
            if (mergeStrategyName != null) {
                if (!request.isOpen())
                    throw new NotAcceptableException("Pull request is closed");
                pullRequestChangeService.changeMergeStrategy(user, request, MergeStrategy.valueOf(mergeStrategyName));
            }

            var assigneeNames = (List<String>) data.remove("assignees");
            if (assigneeNames != null) {
                if (!request.isOpen())
                    throw new NotAcceptableException("Pull request is closed");
                for (var assigneeName : assigneeNames) {
                    User assignee = userService.findByName(assigneeName);
                    if (assignee == null)
                        throw new NotFoundException("Assignee not found: " + assigneeName);
                    if (request.getAssignments().stream().noneMatch(it -> it.getUser().equals(assignee))) {
                        PullRequestAssignment assignment = new PullRequestAssignment();
                        assignment.setRequest(request);
                        assignment.setUser(assignee);
                        pullRequestAssignmentService.create(assignment);
                    }
                }
                for (var assignee : request.getAssignments()) {
                    if (assigneeNames.stream().noneMatch(it -> it.equals(assignee.getUser().getName()))) {
                        pullRequestAssignmentService.delete(assignee);
                    }
                }
            }

            var addReviewerNames = (List<String>) data.remove("addReviewers");
            if (addReviewerNames != null) {
                if (!request.isOpen())
                    throw new NotAcceptableException("Pull request is closed");

                for (var reviewerName : addReviewerNames) {
                    User reviewer = userService.findByName(reviewerName);
                    if (reviewer == null)
                        throw new NotFoundException("Reviewer not found: " + reviewerName);
                    pullRequestReviewService.addReviewer(user, request, reviewer);
                }
            }
            var removeReviewerNames = (List<String>) data.remove("removeReviewers");
            if (removeReviewerNames != null) {
                if (!request.isOpen())
                    throw new NotAcceptableException("Pull request is closed");
                var exclusions = new ArrayList<User>();
                for (var reviewerName : removeReviewerNames) {
                    User reviewer = userService.findByName(reviewerName);
                    if (reviewer == null)
                        throw new NotFoundException("Reviewer not found: " + reviewerName);
                    exclusions.add(reviewer);
                }
                pullRequestReviewService.reconcile(user, request, exclusions);
            }

            var autoMergeEnabled = (Boolean) data.remove("autoMerge");
            if (autoMergeEnabled != null) {
                if (!SecurityUtils.canWriteCode(request.getProject()))
                    throw new UnauthorizedException("Code write permission is required to edit auto merge");
                if (!request.isOpen())
                    throw new NotAcceptableException("Pull request is closed");

                var message = trimToNull((String) data.remove("autoMergeCommitMessage"));
                pullRequestService.changeAutoMerge(user, request, autoMergeEnabled, message);
            }

            return PullRequestHelper.getIdentity(request);
        });
    }

    @Path("/approve-pull-request")
    @Consumes({MediaType.TEXT_PLAIN, MediaType.MULTIPART_FORM_DATA})
    @POST
    public Map<String, Object> approvePullRequest(
                @QueryParam("reference") @NotNull String pullRequestReference,
                @QueryParam("updateNumber") @NotNull Integer updateNumber,
                @Nullable TodPost post) {
        return reviewPullRequest(pullRequestReference, updateNumber, true, post);
    }

    @Path("/request-changes-on-pull-request")
    @Consumes({MediaType.TEXT_PLAIN, MediaType.MULTIPART_FORM_DATA})
    @POST
    public Map<String, Object> requestChangesOnPullRequest(
                @QueryParam("reference") @NotNull String pullRequestReference,
                @QueryParam("updateNumber") @NotNull Integer updateNumber,
                @Nullable TodPost post) {
        return reviewPullRequest(pullRequestReference, updateNumber, false, post);
    }

    private Map<String, Object> reviewPullRequest(String pullRequestReference, int updateNumber,
                                                  boolean approved, @Nullable TodPost post) {
        var subject = SecurityUtils.getSubject();
        var reviewer = SecurityUtils.getUser(subject);
        if (reviewer == null)
            throw new UnauthenticatedException();
        var request = getPullRequest(pullRequestReference);
        var update = request.getUpdate(updateNumber);
        SecurityUtils.checkWorkOnProject(subject, request.getProject());
        pullRequestReviewService.submitDecision(reviewer, update, approved, () -> getReviewSummary(request, post));
        return PullRequestHelper.getIdentity(request);
    }

    @Nullable
    private String getReviewSummary(PullRequest request, @Nullable TodPost post) {
        if (post == null)
            return null;
        var summary = post.commentMarkdown(request, null, PullRequestComment.MAX_CONTENT_LEN);
        return isBlank(summary) ? null : summary;
    }

    @Path("/publish-pull-request-drafts")
    @Consumes({MediaType.TEXT_PLAIN, MediaType.MULTIPART_FORM_DATA})
    @POST
    public Map<String, Object> publishPullRequestDrafts(
                @QueryParam("reference") @NotNull String pullRequestReference,
                @QueryParam("updateNumber") Integer updateNumber,
                @QueryParam("action") @DefaultValue("PUBLISH") PublishAction action,
                @QueryParam("commentId") Set<Long> commentIds,
                @QueryParam("replyId") Set<Long> replyIds,
                @Nullable TodPost post) {
        var subject = SecurityUtils.getSubject();
        var user = SecurityUtils.getUser(subject);
        if (user == null)
            throw new UnauthenticatedException();

        return transactionService.call(() -> {
            var request = getPullRequest(pullRequestReference);
            if (action != PublishAction.PUBLISH && updateNumber == null)
                throw new NotAcceptableException("Update number is required for a review decision");
            var update = action == PublishAction.PUBLISH ? request.getLatestUpdate() : request.getUpdate(updateNumber);
            var drafts = codeCommentService.queryDrafts(user, request);
            if (!commentIds.isEmpty() || !replyIds.isEmpty())
                drafts = selectDrafts(drafts, commentIds, replyIds);
            if (drafts.isEmpty())
                throw new NotAcceptableException("No drafts to publish");
            SecurityUtils.checkWorkOnProject(subject, request.getProject());
            codeCommentService.publishDrafts(user, update, drafts, action, getReviewSummary(request, post));
            return PullRequestHelper.getIdentity(request);
        });
    }

    private List<CodeCommentDraft> selectDrafts(List<CodeCommentDraft> drafts, Set<Long> commentIds, Set<Long> replyIds) {
        var selected = drafts.stream().filter(draft -> draft.replyId() == null
                ? commentIds.contains(draft.commentId()) : replyIds.contains(draft.replyId())).toList();
        if (selected.size() != commentIds.size() + replyIds.size())
            throw new NotAcceptableException("One or more selected drafts are unavailable on this pull request");
        for (var draft : selected) {
            if (draft.replyId() != null && !commentIds.contains(draft.commentId()) && draft.comment().isDraft())
                throw new NotAcceptableException("Include the draft comment when publishing a reply to it");
        }
        return selected;
    }

    private StackRebaseScope parseRebaseScope(@Nullable String scope) {
        try {
            return scope != null ? StackRebaseScope.valueOf(scope) : StackRebaseScope.SINGLE;
        } catch (IllegalArgumentException e) {
            throw new BadRequestException("Unknown rebase scope: " + scope);
        }
    }

    private Map<String, Object> newStackRebaseResponse(PullRequest request) {
        var response = new LinkedHashMap<String, Object>();
        response.put("project", request.getProject().getPath());
        response.put("selected", request.getReference().toString());
        return response;
    }

    private Map<String, Object> newRebaseStepResponse(Project project, StackRebasePlan.Step step) {
        var stepResponse = new LinkedHashMap<String, Object>();
        stepResponse.put("reference", new PullRequestReference(project, step.requestNumber()).toString());
        stepResponse.put("source", step.source());
        stepResponse.put("target", step.target());
        return stepResponse;
    }

    @Path("/get-pull-request-rebase-plan")
    @GET
    public Map<String, Object> getPullRequestRebasePlan(
                @QueryParam("reference") @NotNull String reference,
                @QueryParam("scope") String scope) {
        if (SecurityUtils.getUser() == null)
            throw new UnauthenticatedException();

        var request = getPullRequest(reference);
        var effectiveScope = parseRebaseScope(scope);
        var stack = requireStack(request, effectiveScope == StackRebaseScope.SINGLE);
        var response = newStackRebaseResponse(request);
        if (stack.hasErrors()) {
            response.put("state", "INVALID");
            response.put("errors", PullRequestHelper.getStackErrors(request.getProject(), stack));
            return response;
        }
        var plan = pullRequestService.planStackRebase(request, effectiveScope);
        if (!plan.branchErrors().isEmpty()) {
            var error = plan.branchErrors().get(0);
            throw PullRequestHelper.branchError(new PullRequestReference(request.getProject(), error.requestNumber()),
                    error.branch(), error.code());
        }
        response.put("rebasePlanToken", plan.token());
        response.put("rebasePlan", Map.of("scope", plan.scope(), "steps", plan.steps().stream().map(step -> {
            var stepResponse = newRebaseStepResponse(request.getProject(), step);
            stepResponse.put("sourceTip", step.sourceTip().name());
            stepResponse.put("targetTip", step.targetTip().name());
            return stepResponse;
        }).toList()));
        return response;
    }

    private HttpResponseAwareException staleRebasePlan() {
        return new HttpResponseAwareException(409, Map.of("code", "STALE_REBASE_PLAN"));
    }

    @Path("/rebase-pull-request")
    @POST
    @AuthenticatedBody(maxBytes = 1024)
    public Map<String, Object> rebasePullRequest(
                @QueryParam("reference") @NotNull String reference,
                @QueryParam("scope") String scope,
                @NotNull Map<String, Object> input) {
        var subject = SecurityUtils.getSubject();
        var user = SecurityUtils.getUser(subject);

        var request = getPullRequest(reference);
        var effectiveScope = parseRebaseScope(scope);
        if (!(input.get("rebasePlanToken") instanceof String token) || !token.matches("[0-9a-f]{64}"))
            throw new BadRequestException("Supply the rebasePlanToken from get-pull-request-rebase-plan");
        var project = request.getProject();
        if (!SecurityUtils.canWriteCode(subject, project))
            throw new UnauthorizedException();

        if (!request.isOpen() || !project.equals(request.getSourceProject()))
            throw staleRebasePlan();
        var plan = pullRequestService.planStackRebase(request, effectiveScope);
        if (plan.members().isEmpty() || !plan.branchErrors().isEmpty() || !plan.token().equals(token))
            throw staleRebasePlan();

        var response = newStackRebaseResponse(request);
        response.put("scope", plan.scope());
        var stepResponses = new ArrayList<Map<String, Object>>();
        for (var outcome : pullRequestService.rebaseStack(user, plan, null)) {
            var step = outcome.step();
            var stepResponse = newRebaseStepResponse(project, step);
            stepResponse.put("oldHead", step.sourceTip().name());
            stepResponse.put("newHead", outcome.newHead() != null ? outcome.newHead().name() : null);
            if (outcome.blockingParentNumber() != null) {
                stepResponse.put("status", "skipped");
                stepResponse.put("reason", outcome.reason());
                stepResponse.put("blockingParent",
                        new PullRequestReference(project, outcome.blockingParentNumber()).toString());
            } else if (outcome.failed()) {
                stepResponse.put("status", "failed");
                stepResponse.put("reason", outcome.reason());
                stepResponse.put("message", outcome.message());
                var failureDetails = outcome.failureDetails();
                if (failureDetails != null) {
                    if (failureDetails.conflict() != null)
                        response.put("pendingResolution", toRebaseResponse(pullRequestService.load(step.requestId()), failureDetails));
                    else
                        putUnsupportedDetails(stepResponse, failureDetails.unsupported());
                }
            } else {
                stepResponse.put("status", step.sourceTip().equals(outcome.newHead()) ? "unchanged" : "updated");
            }
            stepResponses.add(stepResponse);
        }
        response.put("steps", stepResponses);
        return response;
    }

    /**
     * Resolve rebase conflicts for one PR within the original selection and scope. Resubmit all
     * resolutions in order, each with its conflict token and files keyed by path.
     * Contents are base64, modes are numeric Git modes, and null entries delete files.
     * Returns CONFLICTS if a later commit in the same PR conflicts.
     * COMPLETED publishes only this PR's source branch.
     */
    @Path("/resolve-pull-request-rebase-conflicts")
    @POST
    @AuthenticatedBody(maxBytes = 24 * 1024 * 1024) // 16 MiB of file data plus Base64 and JSON overhead
    public Map<String, Object> resolvePullRequestRebaseConflicts(
                @QueryParam("reference") @NotNull String reference,
                @QueryParam("scope") String scope,
                @QueryParam("conflictingReference") @NotNull String conflictingReference,
                @NotNull PullRequestRebase.Input input) {
        var subject = SecurityUtils.getSubject();
        var user = SecurityUtils.getUser(subject);

        var effectiveScope = parseRebaseScope(scope);
        try {
            var selectedRequest = getPullRequest(reference);
            var conflictingRequest = reference.equals(conflictingReference)
                    ? selectedRequest : getPullRequest(conflictingReference);
            if (!selectedRequest.getProject().equals(conflictingRequest.getProject()))
                throw new BadRequestException("The conflicting pull request belongs to a different project");
            if (!SecurityUtils.canWriteCode(subject, conflictingRequest.getProject()))
                throw new UnauthorizedException();
            var selection = new RebaseSelection(selectedRequest.getId(), effectiveScope);
            return toRebaseResponse(conflictingRequest,
                    pullRequestService.resolveRebaseConflicts(user, conflictingRequest, input, selection));
        } catch (NotFoundException | StaleRebaseScopeException e) {
            throw new HttpResponseAwareException(409, Map.of("code", "STALE_REBASE_SCOPE"));
        }
    }

    private void putUnsupportedDetails(Map<String, Object> response, PullRequestRebase.Unsupported unsupported) {
        response.put("reason", unsupported.reason());
        response.put("message", unsupported.message());
        response.put("fileCount", unsupported.fileCount());
        response.put("paths", unsupported.paths());
        if (unsupported.originalMerge() != null)
            response.put("originalMerge", unsupported.originalMerge());
    }

    private Map<String, Object> toRebaseResponse(PullRequest request, PullRequestService.RebaseResult result) {
        var response = new LinkedHashMap<String, Object>();
        response.put("reference", request.getReference().toString());
        response.put("sourceBranch", request.getSourceBranch());
        response.put("targetBranch", request.getTargetBranch());
        response.put("sourceHead", result.sourceHead().name());
        response.put("targetHead", result.targetHead().name());
        var unsupported = result.unsupported();
        if (unsupported != null) {
            response.put("status", "UNSUPPORTED");
            putUnsupportedDetails(response, unsupported);
        } else if (result.conflict() != null) {
            response.put("status", "CONFLICTS");
            response.put("conflict", result.conflict());
        } else {
            response.put("status", "COMPLETED");
            response.put("newHead", result.newHead().name());
        }
        return response;
    }

    @Path("/merge-pull-request")
    @Consumes(MediaType.TEXT_PLAIN)
    @POST
    public Map<String, Object> mergePullRequest(
                @QueryParam("reference") @NotNull String pullRequestReference,
                @QueryParam("mergePlanToken") @NotEmpty String mergePlanToken,
                String commitMessage) {
        var subject = SecurityUtils.getSubject();
        var user = SecurityUtils.getUser(subject);
        if (user == null)
            throw new UnauthenticatedException();

        var pullRequest = getPullRequest(pullRequestReference);
        if (!SecurityUtils.canWriteCode(subject, pullRequest.getProject()))
            throw new UnauthorizedException();

        var rebaseErrors = pullRequestService.merge(user, pullRequest, trimToNull(commitMessage), mergePlanToken, null);
        var identity = PullRequestHelper.getIdentity(pullRequest);
        if (rebaseErrors.isEmpty())
            return identity;
        var result = new LinkedHashMap<>(identity);
        result.put("rebaseErrors", rebaseErrors.stream().map(error -> {
            var stepResponse = newRebaseStepResponse(pullRequest.getProject(), error.step());
            stepResponse.put("reason", error.reason());
            stepResponse.put("message", error.message());
            return stepResponse;
        }).toList());
        return result;
    }

    @Path("/discard-pull-request")
    @Consumes(MediaType.TEXT_PLAIN)
    @POST
    public Map<String, Object> discardPullRequest(
                @QueryParam("reference") @NotNull String pullRequestReference,
                String comment) {
        var user = SecurityUtils.getUser();
        if (user == null)
            throw new UnauthenticatedException();

        var pullRequest = getPullRequest(pullRequestReference);

        if (!SecurityUtils.canModifyPullRequest(pullRequest))
            throw new UnauthorizedException();

        pullRequestService.discard(user, pullRequest, trimToNull(comment));
        return PullRequestHelper.getIdentity(pullRequest);
    }

    @Path("/reopen-pull-request")
    @Consumes(MediaType.TEXT_PLAIN)
    @POST
    public Map<String, Object> reopenPullRequest(
                @QueryParam("reference") @NotNull String pullRequestReference,
                String comment) {
        var user = SecurityUtils.getUser();
        if (user == null)
            throw new UnauthenticatedException();

        var pullRequest = getPullRequest(pullRequestReference);

        if (!SecurityUtils.canModifyPullRequest(pullRequest))
            throw new UnauthorizedException();

        pullRequestService.reopen(user, pullRequest, trimToNull(comment));
        return PullRequestHelper.getIdentity(pullRequest);
    }

    @Path("/delete-pull-request-source-branch")
    @Consumes(MediaType.TEXT_PLAIN)
    @POST
    public Map<String, Object> deletePullRequestSourceBranch(
                @QueryParam("reference") @NotNull String pullRequestReference,
                String comment) {
        var user = SecurityUtils.getUser();
        if (user == null)
            throw new UnauthenticatedException();

        var pullRequest = getPullRequest(pullRequestReference);

        if (!SecurityUtils.canModifyPullRequest(pullRequest)
                || !SecurityUtils.canDeleteBranch(pullRequest.getSourceProject(), pullRequest.getSourceBranch())) {
            throw new UnauthorizedException();
        }

        pullRequestService.deleteSourceBranch(user, pullRequest, trimToNull(comment));
        return PullRequestHelper.getIdentity(pullRequest);
    }

    @Path("/restore-pull-request-source-branch")
    @Consumes(MediaType.TEXT_PLAIN)
    @POST
    public Map<String, Object> restorePullRequestSourceBranch(
                @QueryParam("reference") @NotNull String pullRequestReference,
                String comment) {
        var user = SecurityUtils.getUser();
        if (user == null)
            throw new UnauthenticatedException();

        var pullRequest = getPullRequest(pullRequestReference);

        if (!SecurityUtils.canModifyPullRequest(pullRequest)
                || !SecurityUtils.canWriteCode(pullRequest.getSourceProject())) {
            throw new UnauthorizedException();
        }

        pullRequestService.restoreSourceBranch(user, pullRequest, trimToNull(comment));
        return PullRequestHelper.getIdentity(pullRequest);
    }

    @Path("/edit-pull-request-comment")
    @Consumes({MediaType.TEXT_PLAIN, MediaType.MULTIPART_FORM_DATA})
    @POST
    public Map<String, Object> editPullRequestComment(@QueryParam("commentId") @NotNull Long commentId, @NotNull TodPost post) {
        var user = SecurityUtils.getUser();
        if (user == null)
            throw new UnauthenticatedException();
        return transactionService.call(() -> {
            var comment = pullRequestCommentService.load(commentId);
            transactionService.getSession().refresh(comment, LockModeType.PESSIMISTIC_WRITE);
            if (!SecurityUtils.canReadCode(comment.getProject()) || !SecurityUtils.canModifyOrDelete(comment))
                throw new UnauthorizedException();
            var content = post.comment(comment.getRequest(), comment.getContent(), PullRequestComment.MAX_CONTENT_LEN);
            pullRequestCommentService.update(user, comment, content);
            return Map.of("id", comment.getId(), "link", urlService.urlFor(comment, true));
        });
    }

    @Path("/add-pull-request-comment")
    @Consumes({MediaType.TEXT_PLAIN, MediaType.MULTIPART_FORM_DATA})
    @POST
    public Map<String, Object> addPullRequestComment(
                @QueryParam("reference") @NotNull String pullRequestReference, 
                @NotNull TodPost post) {
        return transactionService.call(() -> {
            if (SecurityUtils.getUser() == null)
                throw new UnauthenticatedException();

            var pullRequest = getPullRequest(pullRequestReference);
            SecurityUtils.checkWorkOnProject(pullRequest.getProject());
            var comment = new PullRequestComment();
            comment.setRequest(pullRequest);
            comment.setContent(post.comment(pullRequest, null, PullRequestComment.MAX_CONTENT_LEN));
            comment.setUser(SecurityUtils.getUser());
            comment.setDate(new Date());
            pullRequestCommentService.create(comment);

            return Map.of("id", comment.getId(), "link", urlService.urlFor(comment, true));
        });
    }

    @Path("/add-pull-request-code-comment")
    @Consumes({MediaType.TEXT_PLAIN, MediaType.MULTIPART_FORM_DATA})
    @POST
    public Map<String, Object> addPullRequestCodeComment(
                @QueryParam("reference") @NotNull String pullRequestReference,
                @QueryParam("updateNumber") Integer updateNumber,
                @QueryParam("filePath") @NotNull String filePath,
                @QueryParam("fromLineNumber") int fromLineNumber, // index starts from 1
                @QueryParam("toLineNumber") int toLineNumber, // index starts from 1
                @QueryParam("draft") @DefaultValue("false") boolean draft,
                @NotNull TodPost post) {
        return transactionService.call(() -> {
            var user = SecurityUtils.getUser();
            if (user == null)
                throw new UnauthenticatedException();

            var pullRequest = getPullRequest(pullRequestReference);

            SecurityUtils.checkWorkOnProject(pullRequest.getProject());
            var comment = PullRequestHelper.addCodeComment(pullRequest, user, updateNumber, filePath,
                    fromLineNumber, toLineNumber, draft, post);
            return CodeCommentHelper.getIdentity(comment);
        });
    }

    @Path("/get-code-comment")
    @GET
    public Map<String, Object> getCodeComment(@QueryParam("commentId") @NotNull Long commentId) {
        var ai = getAiForComments();
        var comment = codeCommentService.get(commentId);
        if (comment == null || comment.isDraft())
            throw new NotFoundException("Published code comment not found: " + commentId);
        if (!SecurityUtils.canReadCode(comment.getProject()))
            throw new UnauthorizedException();

        var data = CodeCommentHelper.getDetail(comment, ai);
        var request = comment.getRequest();
        data.put("link", urlService.urlFor(comment, true));
        if (request != null)
            data.put("pullRequest", request.getReference().toString());
        data.put("replies", CodeCommentHelper.getReplies(comment, ai));
        return data;
    }

    @Path("/add-code-comment-reply")
    @Consumes({MediaType.TEXT_PLAIN, MediaType.MULTIPART_FORM_DATA})
    @POST
    public Map<String, Object> addCodeCommentReply(
                @QueryParam("commentId") @NotNull Long commentId,
                @QueryParam("draft") @DefaultValue("false") boolean draft,
                @NotNull TodPost post) {
        return transactionService.call(() -> {
            var comment = codeCommentService.load(commentId);
            return CodeCommentHelper.addReply(SecurityUtils.getSubject(), comment, draft, post);
        });
    }

    @Path("/resolve-code-comment")
    @POST
    public Map<String, Object> resolveCodeComment(@QueryParam("commentId") @NotNull Long commentId) {
        return changeCodeCommentStatus(commentId, true);
    }

    @Path("/unresolve-code-comment")
    @POST
    public Map<String, Object> unresolveCodeComment(@QueryParam("commentId") @NotNull Long commentId) {
        return changeCodeCommentStatus(commentId, false);
    }

    private Map<String, Object> changeCodeCommentStatus(Long commentId, boolean resolved) {
        var comment = codeCommentService.load(commentId);
        var subject = SecurityUtils.getSubject();
        if (!SecurityUtils.canReadCode(subject, comment.getProject()) || !SecurityUtils.canChangeStatus(subject, comment))
            throw new UnauthorizedException();
        codeCommentService.changeStatus(comment, SecurityUtils.getUser(subject), resolved);
        return CodeCommentHelper.getIdentity(comment);
    }

    @SuppressWarnings("unchecked")
    @Path("/run-job")
    @POST
    public Map<String, Object> runJob(
                @QueryParam("project") @NotNull String projectPath,
                @NotNull Map<String, @Valid Serializable> data) {
        var subject = SecurityUtils.getSubject();
        var user = SecurityUtils.getUser(subject);

        if (user == null)
            throw new UnauthenticatedException();

        var project = getProject(projectPath);
        var jobName = trimToNull((String)data.get("jobName"));
        if (jobName == null)
            throw new NotAcceptableException("Job name is required");

        if (!SecurityUtils.canRunJob(subject, project, jobName))
            throw new UnauthorizedException();

        String refName;
        var branch = trimToNull((String)data.get("branch"));
        var tag = trimToNull((String)data.get("tag"));
        var commitHash = trimToNull((String)data.get("commitHash"));
        if (commitHash != null) {
            refName = trimToNull((String)data.get("refName"));
            if (refName == null) {
                throw new NotAcceptableException("Ref name is required when commit hash is specified");
            }
        } else if (branch != null) {            
            refName = GitUtils.branch2ref(branch);
        } else if (tag != null) {
            refName = GitUtils.tag2ref(tag);
        } else {
            throw new NotAcceptableException("Either commit hash, branch or tag should be specified");
        }
        if (commitHash == null)
            commitHash = project.getRevCommit(refName, true).name();
            
        Map<String, List<String>> params;
        var paramData = data.get("params");
        if (paramData instanceof List) {
            params = new HashMap<String, List<String>>();
            List<String> paramPairs = (List<String>) paramData;
            for (var paramPair : paramPairs) {
                var paramName = trimToNull(StringUtils.substringBefore(paramPair, "="));
                var paramValue = trimToNull(StringUtils.substringAfter(paramPair, "="));
                if (paramName != null && paramValue != null)
                    params.computeIfAbsent(paramName, k -> new ArrayList<>()).add(paramValue);
            }
        } else if (paramData instanceof Map) {
            params = (Map<String, List<String>>) paramData;
        } else {
            params = new HashMap<String, List<String>>();
        }

        var reason = trimToNull((String)data.get("reason"));
        if (reason == null)
            throw new NotAcceptableException("Reason is required");
            
        var build = jobService.submit(user, project, ObjectId.fromString(commitHash), jobName,
            params, refName, null, null, reason);
        if (build.isFinished())
            jobService.resubmit(user, build, reason);

        return BuildHelper.getIdentity(build);
    }

    @Path("/get-clone-roots")
    @GET
    public Map<String, String> getCloneRoots() {
        if (SecurityUtils.getUser() == null)
            throw new UnauthenticatedException();

        var cloneRoots = new HashMap<String, String>();
        var systemSetting = settingService.getSystemSetting();
        var serverUrl = systemSetting.getServerUrl();        
        cloneRoots.put("http", serverUrl);
        if (serverConfig.getSshPort() != 0) {
            var sshRootUrl = systemSetting.getSshRootUrl();
            if (sshRootUrl == null)
                sshRootUrl = SystemSetting.deriveSshRootUrl(serverUrl);
            cloneRoots.put("ssh", sshRootUrl);    
        }
        return cloneRoots;
    }

    @Path("/check-build-spec")
    @POST
    @Consumes(MediaType.TEXT_PLAIN)
    @Produces(MediaType.TEXT_PLAIN)
    public Response checkBuildSpec(
                @QueryParam("project") @NotNull String projectPath, 
                @QueryParam("branch") @NotNull String branch,
                @NotNull String buildSpecString) {
        var user = SecurityUtils.getUser();
        if (user == null)
            throw new UnauthenticatedException();

        var project = getProject(projectPath);
        if (!SecurityUtils.canWriteCode(project))
            throw new UnauthorizedException();

        var refName = GitUtils.branch2ref(branch);
        if ((project.getBranchRef(refName) == null && !SecurityUtils.canCreateBranch(project, branch))
                || !SecurityUtils.canModifyFile(project, branch, BuildSpec.BLOB_PATH)) {
            throw new UnauthorizedException("Prohibited by branch protection rule");
        }

        var fileExtension = FileExtension.getExtension(BuildSpec.BLOB_PATH);
        if (project.getBranchProtection(branch, user).getDisallowedFileTypes().stream()
                .anyMatch(type -> type.equalsIgnoreCase(fileExtension))) {
            throw new NotAcceptableException("Prohibited by branch protection rule");
        }

        String schemaNotice = "\n\n**NOTE**: AI assistant may call the getBuildSpecSchema tool to know exact syntax of build spec";
		Project.push(project);
		JobAuthorizationContext.push(new JobAuthorizationContext(project, null, Set.of(new ProjectScopedBranch(project, branch))));
		try {
            var buildSpec = BuildSpec.parse(buildSpecString.getBytes(StandardCharsets.UTF_8));
            List<String> validationErrors = new ArrayList<>();
            for (var violation : validator.validate(buildSpec)) {
                String message = String.format("Error validating build spec (project: %s, location: %s, message: %s)",
                        project.getPath(), violation.getPropertyPath(), violation.getMessage());
                validationErrors.add(message);
            }
            if (validationErrors.isEmpty()) {
                return Response.ok(VersionedYamlDoc.fromBean(buildSpec).toYaml()).build();
            } else {
                return Response.status(NOT_ACCEPTABLE).entity(Joiner.on("\n").join(validationErrors) + schemaNotice).build();
            }
        } catch (Exception e) {
            return Response.status(NOT_ACCEPTABLE).entity(Throwables.getStackTraceAsString(e) + schemaNotice).build();
		} finally {
			JobAuthorizationContext.pop();
			Project.pop();
		}
    }

    private Build getBuild(String referenceString) {
        var buildReference = BuildReference.of(referenceString, null);
        var build = buildService.find(buildReference.getProject(), buildReference.getNumber());
        if (build != null) {
            if (!SecurityUtils.canAccessProject(build.getProject()))
                throw new UnauthorizedException("No permission to access build: " + referenceString);
            return build;
        } else {
            throw new NotFoundException("Build not found: " + referenceString);
        }
    }
    
    private void normalizePullRequestData(Map<String, Serializable> data) {
        for (var entry : data.entrySet()) {
            if (entry.getValue() instanceof String)
                entry.setValue(trimToNull((String) entry.getValue()));
        }
    }    

    private static class VersionInfo {

        @SuppressWarnings("unused")
        String serverVersion;

        @SuppressWarnings("unused")
        String minRequiredTodVersion;

    }

    private record PullRequestContext(ProjectAndBranch target, ProjectAndBranch source, User submitter) {
        PullRequest newRequest() {
            var request = new PullRequest();
            request.setTarget(target);
            request.setSource(source);
            request.setSubmitter(submitter);
            return request;
        }
    }

}
