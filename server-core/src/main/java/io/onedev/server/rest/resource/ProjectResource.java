package io.onedev.server.rest.resource;

import static io.onedev.server.util.DateUtils.parseISO8601Date;
import static io.onedev.server.util.DateUtils.toLocalDate;
import static java.time.ZoneId.systemDefault;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;

import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import jakarta.persistence.Id;
import jakarta.validation.Valid;
import jakarta.validation.Validator;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.DELETE;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.NotAcceptableException;
import jakarta.ws.rs.NotFoundException;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;

import org.apache.shiro.authz.UnauthorizedException;
import org.apache.shiro.subject.Subject;
import io.onedev.server.persistence.dao.Restrictions;
import org.jspecify.annotations.Nullable;

import com.fasterxml.jackson.annotation.JsonProperty;

import io.onedev.commons.utils.ExplicitException;
import io.onedev.server.data.migration.VersionedXmlDoc;
import io.onedev.server.event.ListenerRegistry;
import io.onedev.server.event.project.TrunkBranchesChanged;
import io.onedev.server.git.GitContributor;
import io.onedev.server.git.GitUtils;
import io.onedev.server.model.BaseAuthorization;
import io.onedev.server.model.GroupAuthorization;
import io.onedev.server.model.Iteration;
import io.onedev.server.model.Project;
import io.onedev.server.model.ProjectLabel;
import io.onedev.server.model.UserAuthorization;
import io.onedev.server.model.support.CodeIndexingSetting;
import io.onedev.server.model.support.NamedCodeCommentQuery;
import io.onedev.server.model.support.NamedCommitQuery;
import io.onedev.server.model.support.WebHook;
import io.onedev.server.model.support.build.ProjectBuildSetting;
import io.onedev.server.model.support.code.BranchProtection;
import io.onedev.server.model.support.code.GitPackConfig;
import io.onedev.server.model.support.code.TagProtection;
import io.onedev.server.model.support.issue.ProjectIssueSetting;
import io.onedev.server.model.support.pack.ProjectPackSetting;
import io.onedev.server.model.support.pullrequest.ProjectPullRequestSetting;
import io.onedev.server.model.support.wiki.WikiSetting;
import io.onedev.server.model.support.workspace.ProjectWorkspaceSetting;
import io.onedev.server.persistence.TransactionService;
import io.onedev.server.persistence.dao.EntityCriteria;
import io.onedev.server.rest.annotation.Api;
import io.onedev.server.rest.annotation.EntityCreate;
import io.onedev.server.rest.resource.support.RestConstants;
import io.onedev.server.search.entity.project.ProjectQuery;
import io.onedev.server.security.SecurityUtils;
import io.onedev.server.service.AuditService;
import io.onedev.server.service.IterationService;
import io.onedev.server.service.ProjectService;
import io.onedev.server.service.UrlService;
import io.onedev.server.util.DateUtils;
import io.onedev.server.web.page.project.setting.ContributedProjectSetting;
import io.onedev.server.xodus.CommitInfoService;

@Path("/projects")
@Consumes(MediaType.APPLICATION_JSON)
@Produces(MediaType.APPLICATION_JSON)
@Singleton
public class ProjectResource {

	@Inject
	private ProjectService projectService;

	@Inject
	private TransactionService transactionService;

	@Inject
	private ListenerRegistry listenerRegistry;
	
	@Inject
	private IterationService iterationService;
	
	@Inject
	private CommitInfoService commitInfoService;
	
	@Inject
	private UrlService urlService;

	@Inject
	private AuditService auditService;

	@Inject
	private Validator validator;
		
	@Api(order=100)
	@Path("/{projectId}")
    @GET
    public ProjectData getProject(@PathParam("projectId") Long projectId) {
		Project project = projectService.load(projectId);
    	if (!SecurityUtils.canAccessProject(project))
			throw new UnauthorizedException();
     	return ProjectData.from(project);
    }

	@Api(order=125)
	@Path("/ids/{path:.*}")
	@GET
	public Long getProjectId(@PathParam("path") String path) {
		var project = projectService.findByPath(path);
		if (project != null) {
			if (!SecurityUtils.canAccessProject(project))
				throw new NotFoundException("Project not found or inaccessible: " + path);
			return project.getId();
		} else {
			throw new NotFoundException("Project not found or inaccessible: " + path);
		}
	}
	
	@Api(order=150)
	@Path("/{projectId}/clone-url")
    @GET
    public CloneUrl getCloneURL(@PathParam("projectId") Long projectId) {
		Project project = projectService.load(projectId);
    	if (!SecurityUtils.canAccessProject(project))
			throw new UnauthorizedException();

    	CloneUrl cloneUrl = new CloneUrl();
    	cloneUrl.setHttp(urlService.cloneUrlFor(project, false));
    	cloneUrl.setSsh(urlService.cloneUrlFor(project, true));
    	
    	return cloneUrl;
    }
	
	@Api(order=200)
	@Path("/{projectId}/setting")
    @GET
    public ProjectSetting getSetting(@PathParam("projectId") Long projectId) {
		Project project = projectService.load(projectId);
    	if (!SecurityUtils.canManageProject(project)) 
			throw new UnauthorizedException();
		return ProjectSetting.from(project);
    }
	
	@Api(order=300)
	@Path("/{projectId}/forks")
	@GET
	public Collection<ProjectData> getForks(@PathParam("projectId") Long projectId) {
		Project project = projectService.load(projectId);
		var subject = SecurityUtils.getSubject();
		if (!SecurityUtils.canAccessProject(subject, project))
			throw new UnauthorizedException();
		return project.getForks().stream()
				.filter(fork -> SecurityUtils.canAccessProject(subject, fork))
				.map(ProjectData::from)
				.collect(Collectors.toList());
	}

	@Api(order=350, description = "A base authorization corresponds to a default role. It can be added/removed via <a href='/~help/api/io.onedev.server.rest.resource.BaseAuthorizationResource'>base authorizations resource</a>")
	@Path("/{projectId}/base-authorizations")
    @GET
    public Collection<BaseAuthorization> getBaseAuthorizations(@PathParam("projectId") Long projectId) {
		Project project = projectService.load(projectId);
    	if (!SecurityUtils.canManageProject(project)) 
			throw new UnauthorizedException();
    	return project.getBaseAuthorizations();
    }
		
	@Api(order=400)
	@Path("/{projectId}/group-authorizations")
    @GET
    public Collection<GroupAuthorization> getGroupAuthorizations(@PathParam("projectId") Long projectId) {
		var project = projectService.load(projectId);
		if (!SecurityUtils.canManageProject(project))
			throw new UnauthorizedException();
    	return project.getGroupAuthorizations();
    }

	@Api(order=500)
	@Path("/{projectId}/user-authorizations")
    @GET
    public Collection<UserAuthorization> getUserAuthorizations(@PathParam("projectId") Long projectId) {
		Project project = projectService.load(projectId);
    	if (!SecurityUtils.canManageProject(project)) 
			throw new UnauthorizedException();
    	return project.getUserAuthorizations();
    }

	@Api(order=600, description = "Get list of <a href='/~help/api/io.onedev.server.rest.ProjectLabelResource'>labels</a>")
	@Path("/{projectId}/labels")
	@GET
	public Collection<ProjectLabel> getLabels(@PathParam("projectId") Long projectId) {
		Project project = projectService.load(projectId);
		if (!SecurityUtils.canAccessProject(project))
			throw new UnauthorizedException();
		return project.getLabels();
	}
	
	@Api(order=700)
	@GET
    public List<ProjectData> queryProjects(
    		@QueryParam("query") @Api(description="Syntax of this query is the same as in <a href='/~projects'>projects page</a>", example="\"Name\" is \"projectName\"") String query, 
    		@QueryParam("offset") @Api(example="0") int offset, 
    		@QueryParam("count") @Api(example="100") int count) {

		var subject = SecurityUtils.getSubject();
		if (!SecurityUtils.isAdministrator(subject) && count > RestConstants.MAX_PAGE_SIZE)
    		throw new NotAcceptableException("Count should not be greater than " + RestConstants.MAX_PAGE_SIZE);

		var parsedQuery = ProjectQuery.parse(query);
    	
    	return projectService.query(subject, parsedQuery, false, offset, count).stream()
    			.map(ProjectData::from)
    			.collect(Collectors.toList());
    }
	
	@Api(order=750)
	@Path("/{projectId}/iterations")
    @GET
    public List<Iteration> queryIterations(@PathParam("projectId") Long projectId, @QueryParam("name") String name,
										   @QueryParam("startBefore") @Api(exampleProvider="getDateExample", description="ISO 8601 date") String startBefore,
										   @QueryParam("startAfter") @Api(exampleProvider="getDateExample", description="ISO 8601 date") String startAfter,
										   @QueryParam("dueBefore") @Api(exampleProvider="getDateExample", description="ISO 8601 date") String dueBefore,
										   @QueryParam("dueAfter") @Api(exampleProvider="getDateExample", description="ISO 8601 date") String dueAfter,
										   @QueryParam("closed") Boolean closed, @QueryParam("offset") @Api(example="0") int offset,
										   @QueryParam("count") @Api(example="100") int count) {
		Project project = projectService.load(projectId);
    	if (!SecurityUtils.canAccessProject(project)) 
			throw new UnauthorizedException();

    	if (count > RestConstants.MAX_PAGE_SIZE)
    		throw new NotAcceptableException("Count should not be greater than " + RestConstants.MAX_PAGE_SIZE);
    	
    	EntityCriteria<Iteration> criteria = EntityCriteria.of(Iteration.class);
    	criteria.add(Restrictions.in(Iteration.PROP_PROJECT, project.getSelfAndAncestors()));
    	if (name != null)
    		criteria.add(Restrictions.ilike(Iteration.PROP_NAME, name.replace('%', '*')));
    	if (startBefore != null)
    		criteria.add(Restrictions.le(Iteration.PROP_START_DAY, toLocalDate(parseISO8601Date(startBefore), systemDefault()).toEpochDay()));
    	if (startAfter != null)
    		criteria.add(Restrictions.ge(Iteration.PROP_START_DAY, toLocalDate(parseISO8601Date(startAfter), systemDefault()).toEpochDay()));
    	if (dueBefore != null)
    		criteria.add(Restrictions.le(Iteration.PROP_DUE_DAY, toLocalDate(parseISO8601Date(dueBefore), systemDefault()).toEpochDay()));
    	if (dueAfter != null)
    		criteria.add(Restrictions.ge(Iteration.PROP_DUE_DAY, toLocalDate(parseISO8601Date(dueAfter), systemDefault()).toEpochDay()));
    	if (closed != null)
    		criteria.add(Restrictions.eq(Iteration.PROP_CLOSED, closed));
    	
    	return iterationService.query(criteria, offset, count);
    }
	
	@Api(order=760, description="Get top contributors on default branch")
	@Path("/{projectId}/top-contributors")
	@GET
    public List<GitContributor> getTopContributors(@PathParam("projectId") Long projectId, 
    		@QueryParam("sinceDate") @NotEmpty @Api(description="Since date of format <i>yyyy-MM-dd</i>") String since, 
    		@QueryParam("untilDate") @NotEmpty @Api(description="Until date of format <i>yyyy-MM-dd</i>") String until, 
    		@QueryParam("count") int count) {
		Project project = projectService.load(projectId);
    	if (!SecurityUtils.canReadCode(project))
			throw new UnauthorizedException();
    	
    	if (count > RestConstants.MAX_PAGE_SIZE)
    		throw new NotAcceptableException("Count should not be greater than " + RestConstants.MAX_PAGE_SIZE);
    	
    	int sinceDay = (int) LocalDate.parse(since).toEpochDay();
    	int untilDay = (int) LocalDate.parse(until).toEpochDay();
    	
    	return commitInfoService.getTopContributors(project.getId(), count, sinceDay, untilDay);
    }
	
	@SuppressWarnings("unused")
	private static String getDateExample() {
		return DateUtils.formatISO8601Date(new Date());
	}
	
	@Api(order=800, description="Create new project")
    @POST
    public Long createProject(@NotNull @Valid ProjectData data) {
		var project = new Project();
		data.populate(project, projectService);
		
		var subject = SecurityUtils.getSubject();
		var user = SecurityUtils.getUser(subject);

		checkProjectCreationPermission(subject, project.getParent());
	
		if (project.getParent() != null && project.isSelfOrAncestorOf(project.getParent())) 
			throw new NotAcceptableException("Cannot use current or descendant project as parent");
		
		checkProjectNameDuplication(project);		

		if (project.getForkedFrom() != null) {
			var forkedFrom = project.getForkedFrom();
			if (!SecurityUtils.canReadCode(subject, forkedFrom))
				throw new UnauthorizedException("Not authorized to read code of project '" + forkedFrom.getPath() + "'");
			project.getBuildSetting().setBuildPreservations(forkedFrom.getBuildSetting().getBuildPreservations());
			project.getBuildSetting().setCachePreserveDays(forkedFrom.getBuildSetting().getCachePreserveDays());
			project.getBuildSetting().setJobProperties(forkedFrom.getBuildSetting().getJobProperties());
			project.getBuildSetting().setDefaultFixedIssueFilters(forkedFrom.getBuildSetting().getDefaultFixedIssueFilters());
			project.getBuildSetting().setListParams(forkedFrom.getBuildSetting().getListParams(false));
			project.getBuildSetting().setNamedQueries(forkedFrom.getBuildSetting().getNamedQueries());
			project.setPackSetting(forkedFrom.getPackSetting());
			project.setPullRequestSetting(forkedFrom.getPullRequestSetting());
			project.setWorkspaceSetting(forkedFrom.getWorkspaceSetting());
			project.setNamedCommitQueries(forkedFrom.getNamedCommitQueries());
			project.setIssueSetting(forkedFrom.getIssueSetting());
			project.setNamedCodeCommentQueries(forkedFrom.getNamedCodeCommentQueries());
			projectService.create(user, project);
			projectService.fork(forkedFrom, project);
		} else {
			projectService.create(user, project);
		}

		auditService.audit(project, "created project via RESTful API", null, VersionedXmlDoc.fromBean(data).toXML());

    	return project.getId();
    }

	@Api(order=850, description="Update project")
	@Path("/{projectId}")
	@POST
	public Response updateProject(@PathParam("projectId") Long projectId, @NotNull @Valid ProjectData data) {
		Project project = projectService.load(projectId);

		var subject = SecurityUtils.getSubject();
		if (!SecurityUtils.canManageProject(subject, project))
			throw new UnauthorizedException();

		Long oldParentId = Project.idOf(project.getParent());
		var oldAuditContent = VersionedXmlDoc.fromBean(ProjectData.from(project)).toXML();

		data.populate(project, projectService);

		Project parent = data.getParentId() != null? projectService.load(data.getParentId()) : null;

		if (!Objects.equals(oldParentId, Project.idOf(parent)))
			checkProjectCreationPermission(subject, parent);

		if (parent != null && project.isSelfOrAncestorOf(parent))
			throw new ExplicitException("Cannot use current or descendant project as parent");

		checkProjectNameDuplication(project);

		projectService.update(project);
		auditService.audit(project, "changed project via RESTful API", oldAuditContent,
				VersionedXmlDoc.fromBean(ProjectData.from(project)).toXML());

		return Response.ok().build();
	}
	
	private void checkProjectCreationPermission(Subject subject, @Nullable Project parent) {
		if (parent != null && !SecurityUtils.canCreateChildren(subject, parent))
			throw new UnauthorizedException("Not authorized to create project under '" + parent.getPath() + "'");
		if (parent == null && !SecurityUtils.canCreateRootProjects(subject))
			throw new UnauthorizedException("Not authorized to create root project");
	}
	
	private void checkProjectNameDuplication(Project project) {
		Project parent = project.getParent();
		Project projectWithSameName = projectService.find(parent, project.getName());
		if (projectWithSameName != null && !projectWithSameName.equals(project)) {
			if (parent != null) {
				throw new ExplicitException("Name '" + project.getName() + "' is already used by another project under '"
						+ parent.getPath() + "'");
			} else {
				throw new ExplicitException("Name '" + project.getName() + "' is already used by another root project");
			}
		}
	}
	
	@Api(order=900, description="Update project settings")
	@Path("/{projectId}/setting")
    @POST
    public Response updateSetting(@PathParam("projectId") Long projectId, @NotNull ProjectSetting setting) {
		Project project = projectService.load(projectId);
		if (!SecurityUtils.canManageProject(project))
			throw new UnauthorizedException();
		var issueSetting = setting.getIssueSetting();
		if (issueSetting != null && issueSetting.getBoardSpecs() != null) {
			for (var boardSpec: issueSetting.getBoardSpecs())
				boardSpec.populateEditColumns();
		}
		var violations = validator.validate(setting);
		if (!violations.isEmpty()) {
			var violation = violations.iterator().next();
			throw new ExplicitException(violation.getPropertyPath() + ": " + violation.getMessage());
		}

		var currentTrunks = project.getPullRequestSetting().getTrunkBranches();
		var newTrunks = setting.getPullRequestSetting().getTrunkBranches();
		for (var branch : newTrunks) {
			if (!currentTrunks.contains(branch))
				project.getObjectId(GitUtils.branch2ref(branch), true);
		}
		var oldAuditContent = VersionedXmlDoc.fromBean(ProjectSetting.from(project)).toXML();
		transactionService.run(() -> {
			var previousTrunks = currentTrunks.equals(newTrunks) ? null : project.getPullRequestTrunkBranches();
			setting.fill(project);
			projectService.update(project);
			if (previousTrunks != null)
				listenerRegistry.post(new TrunkBranchesChanged(SecurityUtils.getUser(), project, previousTrunks));
			auditService.audit(project, "changed project settings via RESTful API", oldAuditContent, VersionedXmlDoc.fromBean(setting).toXML());
		});
		
		return Response.ok().build();
    }
	
	@Api(order=1000)
	@Path("/{projectId}")
    @DELETE
    public Response deleteProject(@PathParam("projectId") Long projectId) {
		Project project = projectService.load(projectId);
    	if (!SecurityUtils.canManageProject(project))
			throw new UnauthorizedException();
    	projectService.delete(project);
		if (project.getParent() != null)
			auditService.audit(project.getParent(), "deleted child project \"" + project.getName() + "\" via RESTful API", VersionedXmlDoc.fromBean(ProjectData.from(project)).toXML(), null);
		else
			auditService.audit(null, "deleted root project \"" + project.getName() + "\" via RESTful API", VersionedXmlDoc.fromBean(ProjectData.from(project)).toXML(), null);
    	return Response.ok().build();
    }
	
	public static class CloneUrl implements Serializable {
		
		@Serial
		private static final long serialVersionUID = 1L;

		private String http;
		
		private String ssh;

		public String getHttp() {
			return http;
		}

		public void setHttp(String http) {
			this.http = http;
		}

		public String getSsh() {
			return ssh;
		}

		public void setSsh(String ssh) {
			this.ssh = ssh;
		}
		
	}

	@EntityCreate(Project.class)
	public static class ProjectData implements Serializable {

		@Serial
		private static final long serialVersionUID = 1L;
		
		@Api(order=50)
		@Id
		@JsonProperty(access = JsonProperty.Access.READ_ONLY)
		private Long id;
		
		@Api(order = 100, description="Represents the parent project of this project. Remove this property if "
			+ "the project is a root project when create/update the project. May be null")
		private Long parentId;

		@Api(order = 150, description="Represents the project from which this project is forked. Remove this property if "
			+ "the project is not a fork when create/update the project. May be null")
		private Long forkedFromId;

		@Api(order = 300)
		private String name;

		@Api(order = 400, description="May be empty")
		private String key;

		@JsonProperty(access = JsonProperty.Access.READ_ONLY)
		@Api(order = 450)
		private String path;

		@Api(order = 500, description="May be empty")
		private String description;

		@Api(order = 525)
		private boolean maintenance;

		@JsonProperty(access = JsonProperty.Access.READ_ONLY)
		@Api(order = 550)
		private Date createDate;

		@Api(order = 600)
		private boolean codeManagement = true;

		@Api(order = 625)
		private boolean wikiManagement;
	
		@Api(order = 650)
		private boolean packManagement = true;
		
		@Api(order = 700)
		private boolean issueManagement = true;
	
		@Api(order = 750)
		private boolean timeTracking = false;			
		
		@Api(order = 800, description = "May be empty")
		private String serviceDeskEmailAddress;

		@Api(order = 850)
		private GitPackConfig gitPackConfig;

		@Api(order = 900)
		private CodeIndexingSetting codeIndexingSetting;
		
		public Long getId() {
			return id;
		}

		public void setId(Long id) {
			this.id = id;
		}

		public Long getParentId() {
			return parentId;
		}

		public void setParentId(Long parentId) {
			this.parentId = parentId;
		}

		public Long getForkedFromId() {
			return forkedFromId;
		}

		public void setForkedFromId(Long forkedFromId) {
			this.forkedFromId = forkedFromId;
		}

		@NotEmpty
		public String getName() {
			return name;
		}

		public void setName(String name) {
			this.name = name;
		}

		public String getKey() {
			return key;
		}

		public void setKey(String key) {
			this.key = key;
		}

		public String getPath() {
			return path;
		}

		public void setPath(String path) {
			this.path = path;
		}

		public String getDescription() {
			return description;
		}

		public void setDescription(String description) {
			this.description = description;
		}

		public boolean isMaintenance() {
			return maintenance;
		}

		public void setMaintenance(boolean maintenance) {
			this.maintenance = maintenance;
		}

		public Date getCreateDate() {
			return createDate;
		}

		public void setCreateDate(Date createDate) {
			this.createDate = createDate;
		}

		public boolean isWikiManagement() {
			return wikiManagement;
		}

		public void setWikiManagement(boolean wikiManagement) {
			this.wikiManagement = wikiManagement;
		}

		public boolean isCodeManagement() {
			return codeManagement;
		}

		public void setCodeManagement(boolean codeManagement) {
			this.codeManagement = codeManagement;
		}

		public boolean isPackManagement() {
			return packManagement;
		}

		public void setPackManagement(boolean packManagement) {
			this.packManagement = packManagement;
		}

		public boolean isIssueManagement() {
			return issueManagement;
		}

		public void setIssueManagement(boolean issueManagement) {
			this.issueManagement = issueManagement;
		}

		public boolean isTimeTracking() {
			return timeTracking;
		}

		public void setTimeTracking(boolean timeTracking) {
			this.timeTracking = timeTracking;
		}

		public String getServiceDeskEmailAddress() {
			return serviceDeskEmailAddress;
		}

		public void setServiceDeskEmailAddress(String serviceDeskEmailAddress) {
			this.serviceDeskEmailAddress = serviceDeskEmailAddress;
		}

		@NotNull
		public GitPackConfig getGitPackConfig() {
			return gitPackConfig;
		}

		public void setGitPackConfig(GitPackConfig gitPackConfig) {
			this.gitPackConfig = gitPackConfig;
		}

		@NotNull
		public CodeIndexingSetting getCodeIndexingSetting() {
			return codeIndexingSetting;
		}

		public void setCodeIndexingSetting(CodeIndexingSetting codeIndexingSetting) {
			this.codeIndexingSetting = codeIndexingSetting;
		}

		public void populate(Project project, ProjectService projectService) {
			if (parentId != null)
				project.setParent(projectService.load(getParentId()));
			else
				project.setParent(null);
			if (forkedFromId != null)
				project.setForkedFrom(projectService.load(getForkedFromId()));
			else
				project.setForkedFrom(null);
			project.setName(getName());
			project.setKey(getKey());
			project.setDescription(getDescription());
			project.setMaintenance(isMaintenance());
			project.setCodeManagement(isCodeManagement());
			project.setWikiManagement(isWikiManagement());
			project.setPackManagement(isPackManagement());
			project.setIssueManagement(isIssueManagement());
			project.setTimeTracking(isTimeTracking());
			project.setServiceDeskEmailAddress(getServiceDeskEmailAddress());
			project.setGitPackConfig(getGitPackConfig());
			project.setCodeIndexingSetting(getCodeIndexingSetting());
		}

		public static ProjectData from(Project project) {
			ProjectData data = new ProjectData();
			data.setId(project.getId());
			data.setParentId(Project.idOf(project.getParent()));
			data.setForkedFromId(Project.idOf(project.getForkedFrom()));
			data.setName(project.getName());
			data.setKey(project.getKey());
			data.setPath(project.getPath());
			data.setDescription(project.getDescription());
			data.setMaintenance(project.isMaintenance());
			data.setCreateDate(project.getCreateDate());
			data.setCodeManagement(project.isCodeManagement());
			data.setWikiManagement(project.isWikiManagement());
			data.setPackManagement(project.isPackManagement());
			data.setIssueManagement(project.isIssueManagement());
			data.setTimeTracking(project.isTimeTracking());
			data.setServiceDeskEmailAddress(project.getServiceDeskEmailAddress());
			data.setGitPackConfig(project.getGitPackConfig());
			data.setCodeIndexingSetting(project.getCodeIndexingSetting());

			return data;
		}

	}
	
	public static class ProjectSetting implements Serializable {
		
		@Serial
		private static final long serialVersionUID = 1L;
		
		private ArrayList<BranchProtection> branchProtections = new ArrayList<>();
		
		private ArrayList<TagProtection> tagProtections = new ArrayList<>();
		
		private ProjectIssueSetting issueSetting = new ProjectIssueSetting();

		private WikiSetting wikiSetting = new WikiSetting();
		
		private ProjectBuildSetting buildSetting = new ProjectBuildSetting();
		
		private ProjectPackSetting packSetting = new ProjectPackSetting();
		
		private ProjectPullRequestSetting pullRequestSetting = new ProjectPullRequestSetting();

		private ProjectWorkspaceSetting workspaceSetting = new ProjectWorkspaceSetting();
		
		private ArrayList<NamedCommitQuery> namedCommitQueries = new ArrayList<>();
		
		private ArrayList<NamedCodeCommentQuery> namedCodeCommentQueries = new ArrayList<>();
		
		private ArrayList<WebHook> webHooks = new ArrayList<>();
		
		private ArrayList<ContributedProjectSetting> contributedSettings = new ArrayList<>();

		@NotNull
		public ArrayList<@Valid BranchProtection> getBranchProtections() {
			return branchProtections;
		}

		public void setBranchProtections(ArrayList<BranchProtection> branchProtections) {
			this.branchProtections = branchProtections;
		}

		@NotNull
		public ArrayList<@Valid TagProtection> getTagProtections() {
			return tagProtections;
		}

		public void setTagProtections(ArrayList<TagProtection> tagProtections) {
			this.tagProtections = tagProtections;
		}

		@Valid
		@NotNull
		public WikiSetting getWikiSetting() {
			return wikiSetting;
		}

		public void setWikiSetting(WikiSetting wikiSetting) {
			this.wikiSetting = wikiSetting;
		}

		@Valid
		@NotNull
		public ProjectIssueSetting getIssueSetting() {
			return issueSetting;
		}

		public void setIssueSetting(ProjectIssueSetting issueSetting) {
			this.issueSetting = issueSetting;
		}

		@Valid
		@NotNull
		public ProjectBuildSetting getBuildSetting() {
			return buildSetting;
		}

		public void setBuildSetting(ProjectBuildSetting buildSetting) {
			this.buildSetting = buildSetting;
		}

		@Valid
		@NotNull
		public ProjectPackSetting getPackSetting() {
			return packSetting;
		}

		public void setPackSetting(ProjectPackSetting packSetting) {
			this.packSetting = packSetting;
		}

		@Valid
		@NotNull
		public ProjectPullRequestSetting getPullRequestSetting() {
			return pullRequestSetting;
		}

		public void setPullRequestSetting(ProjectPullRequestSetting pullRequestSetting) {
			this.pullRequestSetting = pullRequestSetting;
		}

		@Valid
		@NotNull
		public ProjectWorkspaceSetting getWorkspaceSetting() {
			return workspaceSetting;
		}

		public void setWorkspaceSetting(ProjectWorkspaceSetting workspaceSetting) {
			this.workspaceSetting = workspaceSetting;
		}

		public ArrayList<@Valid NamedCommitQuery> getNamedCommitQueries() {
			return namedCommitQueries;
		}

		public void setNamedCommitQueries(ArrayList<NamedCommitQuery> namedCommitQueries) {
			this.namedCommitQueries = namedCommitQueries;
		}

		public ArrayList<@Valid NamedCodeCommentQuery> getNamedCodeCommentQueries() {
			return namedCodeCommentQueries;
		}

		public void setNamedCodeCommentQueries(ArrayList<NamedCodeCommentQuery> namedCodeCommentQueries) {
			this.namedCodeCommentQueries = namedCodeCommentQueries;
		}

		@NotNull
		public ArrayList<@Valid WebHook> getWebHooks() {
			return webHooks;
		}

		public void setWebHooks(ArrayList<WebHook> webHooks) {
			this.webHooks = webHooks;
		}

		@NotNull
		public ArrayList<@Valid ContributedProjectSetting> getContributedSettings() {
			return contributedSettings;
		}

		public void setContributedSettings(ArrayList<ContributedProjectSetting> contributedSettings) {
			this.contributedSettings = contributedSettings;
		}
		
		public void fill(Project project) {
			project.setBranchProtections(getBranchProtections());
			project.setTagProtections(getTagProtections());
			project.setBuildSetting(getBuildSetting());
			project.setPackSetting(getPackSetting());
			project.setIssueSetting(getIssueSetting());
			project.setWikiSetting(getWikiSetting());
			project.setNamedCodeCommentQueries(getNamedCodeCommentQueries());
			project.setNamedCommitQueries(getNamedCommitQueries());
			project.setPullRequestSetting(getPullRequestSetting());
			project.setWorkspaceSetting(getWorkspaceSetting());
			project.setWebHooks(getWebHooks());
			var contributedSettings = new LinkedHashMap<String, ContributedProjectSetting>();
			for (var contributedSetting: getContributedSettings())
				contributedSettings.put(contributedSetting.getClass().getName(), contributedSetting);
			project.setContributedSettings(contributedSettings);
		}

		public static ProjectSetting from(Project project) {
			ProjectSetting setting = new ProjectSetting();
			setting.setBranchProtections(project.getBranchProtections());
			setting.setTagProtections(project.getTagProtections());
			setting.setBuildSetting(project.getBuildSetting());
			setting.setPackSetting(project.getPackSetting());
			setting.setIssueSetting(project.getIssueSetting());
			setting.setWikiSetting(project.getWikiSetting());
			setting.setNamedCodeCommentQueries(project.getNamedCodeCommentQueries());
			setting.setNamedCommitQueries(project.getNamedCommitQueries());
			setting.setPullRequestSetting(project.getPullRequestSetting());
			setting.setWorkspaceSetting(project.getWorkspaceSetting());
			setting.setWebHooks(project.getWebHooks());
			setting.getContributedSettings().addAll(project.getContributedSettings().values());
			return setting;
		}

	}
	
}
