package io.onedev.server.plugin.imports.url;

import java.io.Serial;
import java.io.Serializable;
import java.net.URISyntaxException;

import jakarta.validation.ConstraintValidatorContext;
import jakarta.validation.constraints.NotEmpty;

import org.apache.commons.lang3.Strings;
import org.apache.http.client.utils.URIBuilder;
import org.apache.shiro.authz.UnauthorizedException;
import org.jspecify.annotations.Nullable;

import io.onedev.commons.bootstrap.SecretMasker;
import io.onedev.commons.utils.ExplicitException;
import io.onedev.commons.utils.StringUtils;
import io.onedev.commons.utils.TaskLogger;
import io.onedev.server.OneDev;
import io.onedev.server.annotation.ClassValidating;
import io.onedev.server.annotation.Editable;
import io.onedev.server.annotation.Password;
import io.onedev.server.data.migration.VersionedXmlDoc;
import io.onedev.server.git.command.LsRemoteCommand;
import io.onedev.server.model.Project;
import io.onedev.server.persistence.TransactionService;
import io.onedev.server.security.SecurityUtils;
import io.onedev.server.service.AuditService;
import io.onedev.server.service.ProjectService;
import io.onedev.server.util.EditContext;
import io.onedev.server.util.UrlUtils;
import io.onedev.server.validation.Validatable;
import io.onedev.server.web.component.taskbutton.TaskResult;
import io.onedev.server.web.component.taskbutton.TaskResult.PlainMessage;

@Editable
@ClassValidating
public class ImportServer implements Serializable, Validatable {

	@Serial
	private static final long serialVersionUID = 1L;
	
	private String url;
	
	private Authentication authentication;
	
	private String project;
	
	@Editable(order=5, name="URL", description="Specify URL of remote git repository. "
			+ "Only http/https protocol is supported")
	@NotEmpty
	public String getUrl() {
		return url;
	}

	public void setUrl(String url) {
		this.url = url;
	}

	@Editable(order=10, name="Require Autentication")
	public Authentication getAuthentication() {
		return authentication;
	}

	public void setAuthentication(Authentication authentication) {
		this.authentication = authentication;
	}

	@Editable(order=200, placeholderProvider="getProjectPlaceholder", 
			description="Specify project to import into at ${productName} side")
	public String getProject() {
		return project;
	}

	public void setProject(String project) {
		this.project = project;
	}

	@SuppressWarnings("unused")
	private static String getProjectPlaceholder() {
		String url = (String) EditContext.get().getInputValue("url");
		return deriveProjectPath(url);
	}
	
	@Nullable
	private static String deriveProjectPath(String url) {
		String hostAndPath = StringUtils.substringAfter(url, "//");
		if (StringUtils.isNotBlank(hostAndPath)) {
			String path = StringUtils.stripEnd(StringUtils.substringAfter(hostAndPath, "/"), "/");
			if (StringUtils.isNotBlank(path)) {
				if (path.endsWith(".git"))
					path = path.substring(0, path.length()-".git".length());
				return path;
			}
		}
		return null;
	}
	
	TaskResult importProject(@Nullable String parentProjectPath, boolean dryRun, TaskLogger logger) {
		return OneDev.getInstance(TransactionService.class).call(() -> {
			try {
				URIBuilder builder = UrlUtils.newHttpUrlBuilder(getUrl());
				String projectPath = getProject();
				if (projectPath == null)
					projectPath = deriveProjectPath(getUrl());
				if (projectPath == null)
					throw new ExplicitException("Invalid url: " + getUrl());
				
				if (parentProjectPath != null)
					projectPath = parentProjectPath + "/" + projectPath;

				logger.log("Importing from '" + getUrl() + "' to '" + projectPath + "'...");

				Project project = getProjectService().setup(SecurityUtils.getSubject(), projectPath);

				if (!project.isNew() && !SecurityUtils.canManageProject(project)) {
					throw new UnauthorizedException("Import target already exists. " +
							"You need to have project management privilege over it");
				}

				if (project.isNew() || project.getDefaultBranch() == null) {
					logger.log("Cloning code...");

					if (authentication != null)
						builder.setUserInfo(authentication.getUserName(), authentication.getPassword());
					String cloneUrl = builder.build().toString();

					SecretMasker.push(text -> {
						if (authentication != null)
							return Strings.CS.replace(text, authentication.getPassword(), "******");
						else
							return text;
					});
					try {
						if (dryRun) {
							new LsRemoteCommand(cloneUrl).refs("HEAD").quiet(true).run();
						} else {
							if (project.isNew()) {
								getProjectService().create(SecurityUtils.getUser(), project);
								OneDev.getInstance(AuditService.class).audit(project, "created project", null, VersionedXmlDoc.fromBean(project).toXML());
							}
							getProjectService().clone(project, cloneUrl);
						}
					} finally {
						SecretMasker.pop();
					}
					return new TaskResult(true, new PlainMessage("project imported successfully"));
				} else {
					return new TaskResult(false, new PlainMessage("Project already has code"));
				}
			} catch (URISyntaxException e) {
				throw new RuntimeException(e);
			}
		});
	}	
	
	private ProjectService getProjectService() {
		return OneDev.getInstance(ProjectService.class);
	}

	@Override
	public boolean isValid(ConstraintValidatorContext context) {
		if (StringUtils.isNotEmpty(getUrl())) {
			try {
				UrlUtils.newHttpUrlBuilder(getUrl());
			} catch (ExplicitException e) {
				context.disableDefaultConstraintViolation();
				context.buildConstraintViolationWithTemplate(e.getMessage())
						.addPropertyNode("url").addConstraintViolation();
				return false;
			}
		}
		return true;
	}

	@Editable
	public static class Authentication implements Serializable {

		@Serial
		private static final long serialVersionUID = 1L;
		
		private String userName;
		
		private String password;

		@Editable(order=100)
		@NotEmpty
		public String getUserName() {
			return userName;
		}

		public void setUserName(String userName) {
			this.userName = userName;
		}

		@Editable(order=200)
		@Password
		@NotEmpty
		public String getPassword() {
			return password;
		}

		public void setPassword(String password) {
			this.password = password;
		}
		
	}
}
