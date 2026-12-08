package io.onedev.server.buildspec.step;

import java.io.File;
import java.io.Serial;
import java.util.List;
import java.util.stream.Collectors;

import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Pattern;

import org.jspecify.annotations.Nullable;

import com.google.common.net.PercentEscaper;

import io.onedev.commons.codeassist.InputSuggestion;
import io.onedev.commons.utils.FileUtils;
import io.onedev.commons.utils.StringUtils;
import io.onedev.commons.utils.command.Commandline;
import io.onedev.server.annotation.ChoiceProvider;
import io.onedev.server.annotation.DependsOn;
import io.onedev.server.annotation.Editable;
import io.onedev.server.annotation.Interpolative;
import io.onedev.server.annotation.Multiline;
import io.onedev.server.buildspec.BuildSpec;
import io.onedev.server.model.Build;
import io.onedev.server.model.Project;
import io.onedev.server.util.UrlUtils;

@Editable
public abstract class SyncRepository extends ServerSideStep {

	@Serial
	private static final long serialVersionUID = 1L;

	private static final PercentEscaper CREDENTIAL_ESCAPER = new PercentEscaper("-._~", false);

	private String remoteUrl;

	private boolean withCredential;
	
	private String userName;
	
	private String passwordSecret;

	private String certificate;

	private boolean force;
	
	private String proxy;

	@Editable(order=100, name="Remote URL", description="Specify URL of remote git repository. "
			+ "Only http/https protocol is supported")
	@Pattern(regexp = "^http(s)?://.*", message="Only http/https protocol is supported")
	@Interpolative(variableSuggester="suggestVariables", exampleVar = "http://localhost/test")
	@NotEmpty
	public String getRemoteUrl() {
		return remoteUrl;
	}

	@Editable(order=200)
	public void setRemoteUrl(String remoteUrl) {
		this.remoteUrl = remoteUrl;
	}

	static List<InputSuggestion> suggestVariables(String matchWith) {
		return BuildSpec.suggestVariables(matchWith, false, false, false);
	}

	@Editable(order=250, description="Whether or not to use credentials to access remote repository")
	public boolean isWithCredential() {
		return withCredential;
	}

	public void setWithCredential(boolean withCredential) {
		this.withCredential = withCredential;
	}
	
	@Editable(order=300, description="Specify user name to access remote repository")
	@DependsOn(property="withCredential")
	@Interpolative(variableSuggester="suggestVariables")
	@NotEmpty
	public String getUserName() {
		return userName;
	}

	public void setUserName(String userName) {
		this.userName = userName;
	}

	@Editable(order=400, name="Password or Access Token for Remote Repository", 
			description="Specify a <a href='${docsite}/tutorials/cicd/job-secrets' target='_blank'>job secret</a> to be used as password or access token to access remote repository")
	@DependsOn(property="withCredential")
	@NotEmpty
	@ChoiceProvider("getSecretChoices")
	public String getPasswordSecret() {
		return passwordSecret;
	}

	public void setPasswordSecret(String passwordSecret) {
		this.passwordSecret = passwordSecret;
	}
	
	static List<String> getSecretChoices() {
		return Project.get().getHierarchyJobSecrets()
				.stream().map(it->it.getName()).collect(Collectors.toList());
	}

	@Editable(order=450, name="Certificates to Trust", placeholder = "Base64 encoded PEM format, starting with " +
			"-----BEGIN CERTIFICATE----- and ending with -----END CERTIFICATE-----", 
			description = "Specify certificate to trust if you are using self-signed certificate for remote repository")
	@Multiline(monospace = true)
	@Interpolative(variableSuggester="suggestVariables")
	public String getCertificate() {
		return certificate;
	}

	public void setCertificate(String certificate) {
		this.certificate = certificate;
	}

	@Editable(order=500, placeholder = "No proxy", description = "Optionally configure proxy to access remote repository. " +
			"Proxy should be in the format of &lt;proxy host&gt;:&lt;proxy port&gt;")
	public String getProxy() {
		return proxy;
	}

	public void setProxy(String proxy) {
		this.proxy = proxy;
	}
	
	@Editable(order=1000, description="Whether or not use force option to overwrite changes in case ref updating "
			+ "cannot be fast-forwarded")
	public boolean isForce() {
		return force;
	}

	public void setForce(boolean force) {
		this.force = force;
	}
	
	public String getRemoteUrlWithCredential(Build build) {
		// Validate the resolved URL before passing it to Git (OD-2221 and OD-2224).
		var builder = UrlUtils.newHttpUrlBuilder(getRemoteUrl());
		if (isWithCredential()) {
			// Encode the fields separately to preserve colons in usernames.
			String encodedUserName = CREDENTIAL_ESCAPER.escape(getUserName());
			String password = build.getJobAuthorizationContext().getSecretValue(getPasswordSecret());
			String encodedPassword = CREDENTIAL_ESCAPER.escape(password);
			String hostAndPath = StringUtils.substringAfter(builder.setUserInfo(null).toString(), "://");
			return builder.getScheme() + "://" + encodedUserName + ":" + encodedPassword + "@" + hostAndPath;
		} else {
			return builder.toString();
		}
	}
	
	/**
	 * This method adds proxy arguments to provided git command line
	 */
	protected static void configureProxy(Commandline git, @Nullable String proxy) {
		if (proxy != null)
			git.addArgs("-c", "http.proxy=" + proxy, "-c", "https.proxy=" + proxy);
	}
	
	@Nullable
	protected static File writeCertificate(@Nullable String certificate) {
		if (certificate != null) {
			var file = FileUtils.createTempFile("certificate", "pem");
			FileUtils.writeFile(file, certificate);
			return file;
		} else {
			return null;
		}
	}

	protected static void configureCertificate(Commandline git, @Nullable File certificateFile) {
		if (certificateFile != null)
			git.addArgs("-c", "http.sslCAInfo=" + certificateFile.getAbsolutePath());
	}
	
}
