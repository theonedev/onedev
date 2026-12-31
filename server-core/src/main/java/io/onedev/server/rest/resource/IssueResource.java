package io.onedev.server.rest.resource;

import java.io.InputStream;
import java.io.Serial;
import java.io.Serializable;
import java.text.MessageFormat;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.ws.rs.BadRequestException;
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

import org.apache.shiro.authz.UnauthorizedException;
import org.apache.shiro.subject.Subject;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

import io.onedev.server.SubscriptionService;
import io.onedev.server.attachment.AttachmentService;
import io.onedev.server.data.migration.VersionedXmlDoc;
import io.onedev.server.model.Issue;
import io.onedev.server.model.IssueAuthorization;
import io.onedev.server.model.IssueChange;
import io.onedev.server.model.IssueComment;
import io.onedev.server.model.IssueLink;
import io.onedev.server.model.IssueSchedule;
import io.onedev.server.model.IssueVote;
import io.onedev.server.model.IssueWatch;
import io.onedev.server.model.IssueWork;
import io.onedev.server.model.Iteration;
import io.onedev.server.model.Project;
import io.onedev.server.model.PullRequest;
import io.onedev.server.model.support.issue.changedata.IssueOwnEstimatedTimeChangeData;
import io.onedev.server.model.support.issue.changedata.IssueOwnSpentTimeChangeData;
import io.onedev.server.model.support.issue.changedata.IssueTotalEstimatedTimeChangeData;
import io.onedev.server.model.support.issue.changedata.IssueTotalSpentTimeChangeData;
import io.onedev.server.model.support.issue.field.FieldUtils;
import io.onedev.server.model.support.issue.transitionspec.ManualSpec;
import io.onedev.server.rest.annotation.Api;
import io.onedev.server.rest.annotation.EntityCreate;
import io.onedev.server.rest.resource.support.RestConstants;
import io.onedev.server.search.entity.issue.IssueQuery;
import io.onedev.server.search.entity.issue.IssueQueryParseOption;
import io.onedev.server.security.SecurityUtils;
import io.onedev.server.service.AuditService;
import io.onedev.server.service.IssueChangeService;
import io.onedev.server.service.IssueService;
import io.onedev.server.service.IterationService;
import io.onedev.server.service.ProjectService;
import io.onedev.server.service.SettingService;
import io.onedev.server.service.UrlService;
import io.onedev.server.util.ProjectScopedCommit;
import io.onedev.server.web.page.help.ApiHelpUtils;
import io.onedev.server.web.page.help.ValueInfo;

@Api(description="In most cases, issue resource is operated with issue id, which is different from issue number. "
		+ "To get issue id of a particular issue number, use the <a href='/~help/api/io.onedev.server.rest.IssueResource/queryBasicInfo'>Query Basic Info</a> operation with query for "
		+ "instance <code>&quot;Number&quot; is &quot;path/to/project#100&quot;</code> or <code>&quot;Number&quot; is &quot;PROJECTKEY-100&quot;</code>")
@Path("/issues")
@Consumes(MediaType.APPLICATION_JSON)
@Produces(MediaType.APPLICATION_JSON)
@Singleton
public class IssueResource {

	private final SettingService settingService;
	
	private final IssueService issueService;
	
	private final IssueChangeService issueChangeService;
	
	private final IterationService iterationService;
	
	private final ProjectService projectService;
	
	private final ObjectMapper objectMapper;

	private final AuditService auditService;

	private final AttachmentService attachmentService;

	private final UrlService urlService;

	private final SubscriptionService subscriptionService;

	@Inject
	public IssueResource(SettingService settingService, IssueService issueService,
                         IssueChangeService issueChangeService, IterationService iterationService,
                         ProjectService projectService, ObjectMapper objectMapper,
                         AuditService auditService, AttachmentService attachmentService,
                         UrlService urlService, SubscriptionService subscriptionService) {
		this.settingService = settingService;
		this.issueService = issueService;
		this.issueChangeService = issueChangeService;
		this.iterationService = iterationService;
		this.projectService = projectService;
		this.objectMapper = objectMapper;
		this.auditService = auditService;
		this.attachmentService = attachmentService;
		this.urlService = urlService;
		this.subscriptionService = subscriptionService;
	}

	@Api(order=100, exampleProvider = "getIssueExample")
	@Path("/{issueId}")
    @GET
    public Map<String, Object> getIssue(@PathParam("issueId") Long issueId) {
		Issue issue = issueService.load(issueId);
		var subject = SecurityUtils.getSubject();
    	if (!SecurityUtils.canAccessIssue(subject, issue)) 
			throw new UnauthorizedException();
		var issueMap = getIssueMap(subject, issue);
		issueMap.put("branch", issue.getBranch());
		return issueMap;
    }

	private Map<String, Object> getIssueMap(Subject subject, Issue issue) {
		var typeReference = new TypeReference<Map<String, Object>>() {};		
		var issueMap = objectMapper.convertValue(issue, typeReference);
		if (!SecurityUtils.canAccessTimeTracking(issue.getProject())) {
			issueMap.remove("totalEstimatedTime");
			issueMap.remove("totalSpentTime");
			issueMap.remove("ownEstimatedTime");
			issueMap.remove("ownSpentTime");
			issueMap.remove("progress");
		}
		return issueMap;
	}

	@Api(order=200, exampleProvider = "getFieldsExample")
	@Path("/{issueId}/fields")
    @GET
    public Map<String, Serializable> getFields(@PathParam("issueId") Long issueId) {
		Issue issue = issueService.load(issueId);
    	if (!SecurityUtils.canAccessIssue(issue)) 
			throw new UnauthorizedException();

		var issueSetting = settingService.getIssueSetting();
		Map<String, Serializable> fields = new HashMap<>();
		for (var field: issue.getFieldInputs().values()) {
			var fieldSpec = issueSetting.getFieldSpec(field.getName());
			if (fieldSpec != null) {
				var values = field.getMaskedValues();
				if (values.isEmpty())
					fields.put(field.getName(), null);
				else if (fieldSpec.isAllowMultiple())
					fields.put(field.getName(), (Serializable) values);
				else
					fields.put(field.getName(), values.get(0));
			}
		}
		return fields;
    }
	
	@Api(order=300)
	@Path("/{issueId}/changes")
	@GET
	public Collection<IssueChange> getChanges(@PathParam("issueId") Long issueId) {
		Issue issue = issueService.load(issueId);
		if (!SecurityUtils.canAccessIssue(issue))
			throw new UnauthorizedException();

		if (SecurityUtils.canAccessTimeTracking(issue.getProject()))
			return issue.getChanges();

		return issue.getChanges().stream().filter(change -> {
			var data = change.getData();
			return !(data instanceof IssueOwnEstimatedTimeChangeData
					|| data instanceof IssueOwnSpentTimeChangeData
					|| data instanceof IssueTotalEstimatedTimeChangeData
					|| data instanceof IssueTotalSpentTimeChangeData);
		}).toList();
	}
	
	@Api(order=400)
	@Path("/{issueId}/comments")
    @GET
    public Collection<IssueComment> getComments(@PathParam("issueId") Long issueId) {
		Issue issue = issueService.load(issueId);
    	if (!SecurityUtils.canAccessIssue(issue)) 
			throw new UnauthorizedException();
    	return issue.getComments();
    }

	@Api(order=425)
	@Path("/{issueId}/works")
	@GET
	public Collection<IssueWork> getWorks(@PathParam("issueId") Long issueId) {
		Issue issue = issueService.load(issueId);
		if (!SecurityUtils.canAccessIssue(issue) || !SecurityUtils.canAccessTimeTracking(issue.getProject()))
			throw new UnauthorizedException();
		return issue.getWorks();
	}
	
	@Api(order=450)
	@Path("/{issueId}/iterations")
    @GET
    public Collection<Iteration> getIterations(@PathParam("issueId") Long issueId) {
		Issue issue = issueService.load(issueId);
    	if (!SecurityUtils.canAccessIssue(issue)) 
			throw new UnauthorizedException();
    	return issue.getIterations();
    }
	
	@Api(order=500)
	@Path("/{issueId}/votes")
    @GET
    public Collection<IssueVote> getVotes(@PathParam("issueId") Long issueId) {
		Issue issue = issueService.load(issueId);
    	if (!SecurityUtils.canAccessIssue(issue)) 
			throw new UnauthorizedException();
    	return issue.getVotes();
    }
	
	@Api(order=600)
	@Path("/{issueId}/watches")
    @GET
    public Collection<IssueWatch> getWatches(@PathParam("issueId") Long issueId) {
		Issue issue = issueService.load(issueId);
    	if (!SecurityUtils.canAccessIssue(issue)) 
			throw new UnauthorizedException();
    	return issue.getWatches();
    }

	@Api(order=625)
	@Path("/{issueId}/authorizations")
	@GET
	public Collection<IssueAuthorization> getAuthorizations(@PathParam("issueId") Long issueId) {
		Issue issue = issueService.load(issueId);
		if (!SecurityUtils.canModifyIssue(issue))
			throw new UnauthorizedException();
		return issue.getAuthorizations();
	}

	@Api(order=650)
	@Path("/{issueId}/links")
	@GET
	public Collection<IssueLink> getLinks(@PathParam("issueId") Long issueId) {
		Issue issue = issueService.load(issueId);
		var subject = SecurityUtils.getSubject();
		if (!SecurityUtils.canAccessIssue(subject, issue))
			throw new UnauthorizedException();
		return issue.getLinks().stream()
				.filter(link -> SecurityUtils.canAccessIssue(subject, link.getLinked(issue)))
				.toList();
	}
	
	@Api(order=700)
	@Path("/{issueId}/pulls")
    @GET
    public Collection<PullRequest> getPullRequests(@PathParam("issueId") Long issueId) {
		Issue issue = issueService.load(issueId);
    	if (!SecurityUtils.canAccessIssue(issue) || !SecurityUtils.canReadCode(issue.getProject()))
			throw new UnauthorizedException();
    	return issue.getPullRequests();
    }
	
	@Api(order=800)
	@Path("/{issueId}/commits")
    @GET
    public List<FixCommit> getCommits(@PathParam("issueId") Long issueId) {
		Issue issue = issueService.load(issueId);
    	if (!SecurityUtils.canAccessIssue(issue) || !SecurityUtils.canReadCode(issue.getProject()))
			throw new UnauthorizedException();
    	
    	List<FixCommit> issueCommits = new ArrayList<>();
    	for (ProjectScopedCommit commit: issue.getFixCommits(false)) {
    		FixCommit issueCommit = new FixCommit();
    		issueCommit.setProjectId(commit.getProject().getId());
    		issueCommit.setCommitHash(commit.getCommitId().name());
    		issueCommits.add(issueCommit);
    	}
    	return issueCommits;
    }
	
	@Api(order=900, exampleProvider = "getIssuesExample")
	@GET
    public List<Map<String, Object>> queryIssues(
    		@QueryParam("query") @Api(description="Syntax of this query is the same as in <a href='/~issues'>issues page</a>", example="\"State\" is \"Open\"") String query,
			@QueryParam("withFields") @Api(description = "Whether or not to include issue fields. Default to false", example="true") Boolean withFields, 
    		@QueryParam("offset") @Api(example="0") int offset, 
    		@QueryParam("count") @Api(example="100") int count) {
		
		var subject = SecurityUtils.getSubject();
    	if (!SecurityUtils.isAdministrator(subject) && count > RestConstants.MAX_PAGE_SIZE)
    		throw new NotAcceptableException("Count should not be greater than " + RestConstants.MAX_PAGE_SIZE);

		IssueQueryParseOption option = new IssueQueryParseOption().withCurrentUserCriteria(true);
		var parsedQuery = IssueQuery.parse(null, query, option, true);

		var issues = new ArrayList<Map<String, Object>>();
		for (var issue: issueService.query(subject, null, parsedQuery, false, offset, count)) {
			var issueMap = getIssueMap(subject, issue);
			if (withFields != null && withFields)
				issueMap.put("fields", issue.getFields());
			issues.add(issueMap);
		}
		
		return issues;
    }
	
	@SuppressWarnings("unused")
	private static Map<String, Object> getIssueExample() {
		var issueMap = ApiHelpUtils.getExampleMap(Issue.class, ValueInfo.Origin.READ_BODY);
		issueMap.put("branch", "string");
		return issueMap;
	}

	@SuppressWarnings("unused")
	private static List<Map<String, Object>> getIssuesExample() {
		var issues = new ArrayList<Map<String, Object>>();
		issues.add(ApiHelpUtils.getExampleMap(Issue.class, ValueInfo.Origin.READ_BODY));
		return issues;
	}

	@Api(order=1000)
    @POST
    public Long createIssue(@NotNull @Valid IssueOpenData data) {
		var subject = SecurityUtils.getSubject();
    	var user = SecurityUtils.getUser(subject);
    	
		Project project = projectService.load(data.getProjectId());
    	if (!SecurityUtils.canAccessProject(project))
			throw new UnauthorizedException();
		SecurityUtils.checkWorkOnProject(project);

		if (data.getIterationIds() != null && !data.getIterationIds().isEmpty() && !SecurityUtils.canScheduleIssues(project))
			throw new UnauthorizedException("No permission to schedule issue. Remove iterationIds if you want to create issue without scheduling it.");

		if (data.getOwnEstimatedTime() != null) {
 			if (!subscriptionService.isSubscriptionActive())			
				throw new NotAcceptableException("An active subscription is required for this feature");
			if (!project.isTimeTracking())
				throw new NotAcceptableException("Time tracking needs to be enabled for the project");
			if (!SecurityUtils.canScheduleIssues(project))
				throw new UnauthorizedException("Issue schedule permission required to set own estimated time. Remove ownEstimatedTime if you want to create issue without setting own estimated time.");
		}

		var issueSetting = settingService.getIssueSetting();
		
		Issue issue = new Issue();
		issue.setTitle(data.getTitle());
		issue.setDescription(data.getDescription());
		issue.setConfidential(data.isConfidential());
		issue.setProject(project);
		issue.setSubmitDate(new Date());
		issue.setSubmitter(user);
		issue.setState(issueSetting.getInitialStateSpec().getName());
		if (data.getOwnEstimatedTime() != null)
			issue.setOwnEstimatedTime(data.getOwnEstimatedTime());

		if (data.getIterationIds() != null) {
			for (Long iterationId : data.getIterationIds()) {
				Iteration iteration = iterationService.load(iterationId);
				if (!iteration.getProject().isSelfOrAncestorOf(project))
					throw new BadRequestException("Iteration is not defined in project hierarchy of the issue");
				IssueSchedule schedule = new IssueSchedule();
				schedule.setIssue(issue);
				schedule.setIteration(iteration);
				issue.getSchedules().add(schedule);
			}
		}

		issue.setFieldValues(FieldUtils.getFieldValues(subject, project, data.fields));
		issueService.open(issue);

		return issue.getId();
    }
	
	@Api(order=1100)
	@Path("/{issueId}/title")
    @POST
    public Response setTitle(@PathParam("issueId") Long issueId, @NotEmpty String title) {
		Issue issue = issueService.load(issueId);
		var subject = SecurityUtils.getSubject();
		var user = SecurityUtils.getUser(subject);
    	if (!SecurityUtils.canModifyIssue(subject, issue))
			throw new UnauthorizedException();
		issueChangeService.changeTitle(user, issue, title);
		return Response.ok().build();
    }
	
	@Api(order=1200)
	@Path("/{issueId}/description")
    @POST
    public Response setDescription(@PathParam("issueId") Long issueId, String description) {
		Issue issue = issueService.load(issueId);
		var subject = SecurityUtils.getSubject();
		var user = SecurityUtils.getUser(subject);
    	if (!SecurityUtils.canModifyIssue(subject, issue))
			throw new UnauthorizedException();
		issueChangeService.changeDescription(user, issue, description);
		return Response.ok().build();
    }
	
	@Api(order=1250)
	@Path("/{issueId}/confidential")
    @POST
    public Response setConfidential(@PathParam("issueId") Long issueId, boolean confidential) {
		Issue issue = issueService.load(issueId);
		var subject = SecurityUtils.getSubject();
		var user = SecurityUtils.getUser(subject);
    	if (!SecurityUtils.canModifyIssue(subject, issue))
			throw new UnauthorizedException();
		issueChangeService.changeConfidential(user, issue, confidential);
		return Response.ok().build();
    }

	@Api(order=1275)
	@Path("/{issueId}/own-estimated-time")
	@POST
	public Response setOwnEstimatedTime(@PathParam("issueId") Long issueId, int minutes) {
		Issue issue = issueService.load(issueId);
		var subject = SecurityUtils.getSubject();
		var user = SecurityUtils.getUser(subject);
		if (!subscriptionService.isSubscriptionActive())
			throw new NotAcceptableException("An active subscription is required for this feature");
		if (!issue.getProject().isTimeTracking())
			throw new NotAcceptableException("Time tracking needs to be enabled for the project");
		if (!SecurityUtils.canScheduleIssues(issue.getProject()))
			throw new UnauthorizedException("Issue schedule permission required to set own estimated time");
		issueChangeService.changeOwnEstimatedTime(user, issue, minutes);
		return Response.ok().build();
	}
	
	@Api(order=1300, description="Schedule issue into specified iterations with list of iteration id")
	@Path("/{issueId}/iterations")
    @POST
    public Response setIterations(@PathParam("issueId") Long issueId, List<Long> iterationIds) {
		Issue issue = issueService.load(issueId);
		var subject = SecurityUtils.getSubject();
		var user = SecurityUtils.getUser(subject);
    	if (!SecurityUtils.canScheduleIssues(subject, issue.getProject()))
			throw new UnauthorizedException("Issue schedule permission required to set iterations");
		
    	Collection<Iteration> iterations = new HashSet<>();
    	for (Long iterationId: iterationIds) {
    		Iteration iteration = iterationService.load(iterationId);
	    	if (!iteration.getProject().isSelfOrAncestorOf(issue.getProject()))
	    		throw new NotAcceptableException("Iteration is not defined in project hierarchy of the issue");
	    	iterations.add(iteration);
    	}
    	
    	issueChangeService.changeIterations(user, issue, iterations);
    	
		return Response.ok().build();
    }
	
	@Api(order=1400)
	@Path("/{issueId}/fields")
    @POST
    public Response setFields(@PathParam("issueId") Long issueId, @NotNull @Api(exampleProvider = "getFieldsExample") Map<String, Serializable> fields) {
		Issue issue = issueService.load(issueId);
		var subject = SecurityUtils.getSubject();
		var user = SecurityUtils.getUser(subject);
		
    	if (!SecurityUtils.canEditIssueFields(subject, issue)) {
			throw new UnauthorizedException();
		}

		issueChangeService.changeFields(user, issue, FieldUtils.getFieldValues(subject, issue.getProject(), fields));
		return Response.ok().build();
    }

	private static Map<String, Serializable> getFieldsExample() {
		var example = new LinkedHashMap<String, Serializable>();
		example.put("field1", "value1");
		example.put("field2", new String[]{"value1", "value2"});
		return example;
	}

	@Api(order=1500)
	@Path("/{issueId}/state-transitions")
    @POST
    public Response transitState(@PathParam("issueId") Long issueId, @NotNull @Valid StateTransitionData data) {
		Issue issue = issueService.load(issueId);
		var subject = SecurityUtils.getSubject();
		var user = SecurityUtils.getUser(subject);
		ManualSpec transition = issue.getProject().getManualSpec(subject, issue, data.getState());
		if (transition == null) {
			var message = MessageFormat.format(
				"No applicable manual transition spec found for current user (issue: {0}, from state: {1}, to state: {2})",
				issue.getReference().toString(), issue.getState(), data.getState());
			throw new NotAcceptableException(message);
		}
    	
		var fieldValues = FieldUtils.getFieldValues(subject, issue.getProject(), data.getFields());
		issueChangeService.changeState(user, issue, data.getState(), fieldValues, 
				transition.getPromptFields(), transition.getRemoveFields(), data.getComment());
		return Response.ok().build();
    }

	@Api(order=1550, example = "/~downloads/projects/1/attachments/6a5a1a20-c8c0-44a5-a1bb-8a3d2a830094/attachment.txt", 
			description = "Upload attachment to issue and get attachment url via response. This url can then be used in issue description or comment")
	@Path("/{issueId}/attachments/{preferredAttachmentName}")
    @POST
	@Consumes(MediaType.APPLICATION_OCTET_STREAM)
    public String uploadAttachment(@PathParam("issueId") Long issueId, @PathParam("preferredAttachmentName") String preferredAttachmentName, InputStream input) {
		Issue issue = issueService.load(issueId);
    	if (!SecurityUtils.canModifyIssue(issue))
			throw new UnauthorizedException();
			
		var attachmentName = attachmentService.saveAttachment(issue.getProject().getId(), issue.getUUID(), preferredAttachmentName, input);
		var url = urlService.urlForAttachment(issue.getProject(), issue.getUUID(), attachmentName, false);
		return url;
    }

	@Api(order=1575, description="Create the issue branch or return its name unchanged if it already exists.")
	@Path("/{issueId}/branch")
	@POST
	public String createBranch(@PathParam("issueId") Long issueId,
			@QueryParam("from") @Api(example="develop", description="Branch, tag, or commit to start from. "
					+ "If omitted, use the issue's commit or build when available, otherwise the project's default branch.") String from) {
		Issue issue = issueService.load(issueId);
		return issueService.ensureBranch(SecurityUtils.getSubject(), issue, from);
	}
	
	@Api(order=1600)
	@Path("/{issueId}")
    @DELETE
    public Response deleteIssue(@PathParam("issueId") Long issueId) {
    	Issue issue = issueService.load(issueId);
    	if (!SecurityUtils.canManageIssues(issue.getProject()))
			throw new UnauthorizedException();
		issueService.delete(issue);
		var oldAuditContent = VersionedXmlDoc.fromBean(issue).toXML();
		auditService.audit(issue.getProject(), "deleted issue \"" + issue.getReference().toString(issue.getProject()) + "\" via RESTful API", oldAuditContent, null);
    	return Response.ok().build();
    }
	
	@EntityCreate(Issue.class)
	public static class IssueOpenData implements Serializable {

		@Serial
		private static final long serialVersionUID = 1L;

		@Api(order=100)
		private Long projectId;
		
		@Api(order=200)
		private String title;
		
		@Api(order=300)
		private String description;
		
		@Api(order=400)
		private boolean confidential;
		
		@Api(order=450, description = "Own estimated time in minutes. Only be used when subscription is active and time tracking is enabled")
		private Integer ownEstimatedTime;
		
		@Api(order=500)
		private List<Long> iterationIds = new ArrayList<>();
		
		@Api(order=600, exampleProvider = "getFieldsExample")
		private Map<String, Serializable> fields = new HashMap<>();

		@NotNull
		public Long getProjectId() {
			return projectId;
		}

		public void setProjectId(Long projectId) {
			this.projectId = projectId;
		}

		@NotNull
		public String getTitle() {
			return title;
		}

		public void setTitle(String title) {
			this.title = title;
		}

		public String getDescription() {
			return description;
		}

		public void setDescription(String description) {
			this.description = description;
		}

		public boolean isConfidential() {
			return confidential;
		}

		public void setConfidential(boolean confidential) {
			this.confidential = confidential;
		}

		public Integer getOwnEstimatedTime() {
			return ownEstimatedTime;
		}

		public void setOwnEstimatedTime(Integer ownEstimatedTime) {
			this.ownEstimatedTime = ownEstimatedTime;
		}
		
		public List<Long> getIterationIds() {
			return iterationIds;
		}

		public void setIterationIds(List<Long> iterationIds) {
			this.iterationIds = iterationIds;
		}

		@NotNull
		public Map<String, Serializable> getFields() {
			return fields;
		}

		public void setFields(Map<String, Serializable> fields) {
			this.fields = fields;
		}
		
		@SuppressWarnings("unused")
		private static Map<String, Serializable> getFieldsExample() {
			return IssueResource.getFieldsExample();
		}
	}
	
	public static class StateTransitionData implements Serializable {

		@Serial
		private static final long serialVersionUID = 1L;

		@Api(order=100)
		private String state;
		
		@Api(order=200, exampleProvider = "getFieldsExample")
		private Map<String, Serializable> fields = new HashMap<>();
				
		@Api(order=400)
		private String comment;

		@NotEmpty
		public String getState() {
			return state;
		}

		public void setState(String state) {
			this.state = state;
		}

		@NotNull
		public Map<String, Serializable> getFields() {
			return fields;
		}

		public void setFields(Map<String, Serializable> fields) {
			this.fields = fields;
		}

		public String getComment() {
			return comment;
		}

		public void setComment(String comment) {
			this.comment = comment;
		}
		
		@SuppressWarnings("unused")
		private static Map<String, Serializable> getFieldsExample() {
			return IssueResource.getFieldsExample();
		}
		
	}

	public static class FixCommit implements Serializable {
		
		@Serial
		private static final long serialVersionUID = 1L;

		private Long projectId;
		
		private String commitHash;

		public Long getProjectId() {
			return projectId;
		}

		public void setProjectId(Long projectId) {
			this.projectId = projectId;
		}

		public String getCommitHash() {
			return commitHash;
		}

		public void setCommitHash(String commitHash) {
			this.commitHash = commitHash;
		}
		
	}
	
}
