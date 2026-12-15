package io.onedev.server.buildspec.step;

import static io.onedev.server.buildspec.step.StepGroup.DOCKER_IMAGE;
import static java.util.stream.Collectors.toList;

import java.io.Serial;
import java.io.Serializable;
import java.util.ArrayList;
import java.util.List;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;

import io.onedev.commons.codeassist.InputSuggestion;
import io.onedev.k8shelper.BuildImageFacade;
import io.onedev.k8shelper.StepFacade;
import io.onedev.server.annotation.Path;
import io.onedev.server.annotation.Editable;
import io.onedev.server.annotation.Interpolative;
import io.onedev.server.annotation.NoSpace;
import io.onedev.server.annotation.ReservedOptions;
import io.onedev.server.buildspec.BuildSpec;
import io.onedev.server.buildspec.param.ParamCombination;
import io.onedev.server.model.Build;
import io.onedev.server.model.support.administration.DockerAware;
import io.onedev.server.model.support.administration.jobexecutor.JobExecutor;
import io.onedev.server.model.support.administration.jobexecutor.KubernetesAware;
import io.onedev.server.model.support.administration.jobexecutor.SandboxAware;

@Editable(order=160, name="Build Image (Buildx)", group = DOCKER_IMAGE, description="Build docker image with buildx. " +
		"This step can be executed by docker or sandbox executors. Docker executors use their configured buildx " +
		"builder; sandbox executors use the default builder inside the sandbox. To build image with Kubernetes executor, please use kaniko " +
		"step instead")
public class BuildImageStep extends Step {

	@Serial
	private static final long serialVersionUID = 1L;

	private String buildPath;
	
	private String dockerfile;

	private Output output = new RegistryOutput();
	
	private List<RegistryLogin> registryLogins = new ArrayList<>();
	
	private String platforms;

	private String moreOptions;

	@Editable(order=100, description="Optionally specify build path relative to <a href='${docsite}/concepts#job-workdir' target='_blank'>job working directory</a>. "
			+ "Leave empty to use job working directory itself")
	@Interpolative(variableSuggester="suggestVariables")
	@Path(Path.Type.RELATIVE)
	public String getBuildPath() {
		return buildPath;
	}

	public void setBuildPath(String buildPath) {
		this.buildPath = buildPath;
	}

	@Editable(order=200, description="Optionally specify Dockerfile relative to <a href='${docsite}/concepts#job-workdir' target='_blank'>job working directory</a>. "
			+ "Leave empty to use file <tt>Dockerfile</tt> under build path specified above")
	@Interpolative(variableSuggester="suggestVariables")
	@Path(Path.Type.RELATIVE)
	public String getDockerfile() {
		return dockerfile;
	}

	public void setDockerfile(String dockerfile) {
		this.dockerfile = dockerfile;
	}

	@Editable(order=300)
	@NotNull
	public Output getOutput() {
		return output;
	}

	public void setOutput(Output output) {
		this.output = output;
	}

	@Editable(order=1000, group="More Settings", description="Optionally specify registry logins to override " +
			"those defined in job executor. For built-in registry, use <code>@server_url@</code> for registry url, " +
			"<code>@job_token@</code> for user name, and access token secret for password secret")
	public List<@Valid RegistryLogin> getRegistryLogins() {
		return registryLogins;
	}

	public void setRegistryLogins(List<RegistryLogin> registryLogins) {
		this.registryLogins = registryLogins;
	}
	
	@Editable(order=1300, group = "More Settings", placeholder = "Current platform", description = "Optionally specify " +
			"<span class='text-info'>comma separated</span> platforms to build, for instance <tt>linux/amd64,linux/arm64</tt>. " +
			"Leave empty to build for platform of the node running the job")
	@Interpolative(variableSuggester="suggestVariables")
	@NoSpace
	public String getPlatforms() {
		return platforms;
	}

	public void setPlatforms(String platforms) {
		this.platforms = platforms;
	}
	
	@Editable(order=1400, group = "More Settings", description="Optionally specify additional options for " +
			"buildx build command")
	@Interpolative(variableSuggester="suggestVariables")
	@ReservedOptions({"--", "(--builder|--platform|--push|--load|--file|--tag|--output)(=.*)?", "(-q*[fto]).*"})
	public String getMoreOptions() {
		return moreOptions;
	}

	public void setMoreOptions(String moreOptions) {
		this.moreOptions = moreOptions;
	}

	static List<InputSuggestion> suggestVariables(String matchWith) {
		return BuildSpec.suggestVariables(matchWith, true, true, false);
	}
	
	@Override
	public StepFacade getFacade(Build build, JobExecutor jobExecutor, String jobToken, ParamCombination paramCombination) {
		var registryLogins = getRegistryLogins().stream().map(it->it.getFacade(build)).collect(toList());
		return new BuildImageFacade(getBuildPath(), getDockerfile(), getOutput().getFacade(), 
				registryLogins, getPlatforms(), getMoreOptions());
	}
	
	@Override
	public boolean isApplicable(Build build, JobExecutor executor) {
		return executor instanceof SandboxAware
				|| executor instanceof DockerAware && !(executor instanceof KubernetesAware);
	}

	@Editable
	public static interface Output extends Serializable {
		
		BuildImageFacade.Output getFacade();
		
	}
	
	@Editable(order=100, name="Push to container registry")
	public static class RegistryOutput implements Output {

		@Serial
		private static final long serialVersionUID = 1L;

		private String tags;

		private boolean insecureRegistry;

		@Editable(order=100, description="Specify image tags to push, for instance <tt>registry-server:5000/myorg/myrepo:latest</tt>. " +
				"Make sure to use <b>same host</b> as specified in server url of system settings if you want to push to " +
				"built-in registry, or simply use the form <tt>@server@/&lt;project path&gt;/&lt;repo name&gt;:&lt;tag name&gt;</tt>. Multiple " +
				"tags should be separated with space")
		@Interpolative(variableSuggester="suggestVariables")
		@NotEmpty
		public String getTags() {
			return tags;
		}

		public void setTags(String tags) {
			this.tags = tags;
		}

		@Editable(order=200, name="Allow Insecure Registry", description="Set <tt>registry.insecure=true</tt> for all tags " +
				"pushed by this step. Use only on trusted networks, as this allows HTTP or unverified HTTPS. " +
				"You may still need to configure the builder to pull base images and the client to trust the registry's token provider.")
		public boolean isInsecureRegistry() {
			return insecureRegistry;
		}

		public void setInsecureRegistry(boolean insecureRegistry) {
			this.insecureRegistry = insecureRegistry;
		}

		static List<InputSuggestion> suggestVariables(String matchWith) {
			return BuildSpec.suggestVariables(matchWith, true, true, false);
		}

		@Override
		public BuildImageFacade.Output getFacade() {
			return new BuildImageFacade.RegistryOutput(getTags(), isInsecureRegistry());
		}
	}
	
	@Editable(order=200, name="Export as OCI layout")
	public static class OCIOutput implements Output {

		@Serial
		private static final long serialVersionUID = 1L;
		
		private String destPath;

		@Editable(name="OCI Layout Directory", description = "Specify relative path under <a href='${docsite}/concepts#job-workdir' target='_blank'>job working directory</a> to store OCI layout")
		@Path(Path.Type.RELATIVE)
		@NoSpace
		@Interpolative(variableSuggester="suggestVariables")
		@NotEmpty
		public String getDestPath() {
			return destPath;
		}

		public void setDestPath(String destPath) {
			this.destPath = destPath;
		}

		static List<InputSuggestion> suggestVariables(String matchWith) {
			return BuildSpec.suggestVariables(matchWith, true, true, false);
		}
		
		@Override
		public BuildImageFacade.Output getFacade() {
			return new BuildImageFacade.OCIOutput(destPath);
		}

	}
	
}
