package io.onedev.server.web.resource;

import com.google.common.collect.Sets;
import io.onedev.agent.Agent;
import io.onedev.commons.bootstrap.Bootstrap;
import io.onedev.commons.utils.*;
import io.onedev.server.OneDev;
import io.onedev.server.model.AgentToken;
import io.onedev.server.oem.OemService;
import io.onedev.server.security.SecurityUtils;
import io.onedev.server.service.AgentService;
import io.onedev.server.service.AgentTokenService;
import io.onedev.server.service.SettingService;
import org.apache.commons.io.IOUtils;
import org.apache.shiro.authz.UnauthorizedException;
import org.apache.tika.mime.MimeTypes;
import org.apache.wicket.request.resource.AbstractResource;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.Collection;
import java.util.Properties;

import static java.util.Objects.requireNonNull;

public class AgentResource extends AbstractResource {

	@Serial
	private static final long serialVersionUID = 1L;

	@Override
	protected ResourceResponse newResourceResponse(Attributes attributes) {
		if (!SecurityUtils.isAdministrator()) 
			throw new UnauthorizedException();
		
		if (!new File(Bootstrap.installDir, "agent").exists())
			throw new ExplicitException("No agent package to download");

		ResourceResponse response = new ResourceResponse();
		response.setContentType(MimeTypes.OCTET_STREAM);
		response.disableCaching();
		
		String fileName = StringUtils.substringAfterLast(
				attributes.getRequest().getUrl().getPath(), "/");
		response.setFileName(fileName);
		
		response.setWriteCallback(new WriteCallback() {

			@Override
			public void writeData(Attributes attributes) throws IOException {
				File tempDir = FileUtils.createTempDir("agent");
				try {
					String agentVersion = OneDev.getInstance(AgentService.class).getAgentVersion();
					
					File agentDir = new File(tempDir, "agent");
					FileUtils.copyDirectoryToDirectory(new File(Bootstrap.installDir, "agent"), agentDir);
					
					String wrapperConfContent = FileUtils.readFileToString(
							new File(agentDir, "agent/conf/wrapper.conf"), StandardCharsets.UTF_8);
					wrapperConfContent = wrapperConfContent.replace("agentVersion", agentVersion);
					FileUtils.writeStringToFile(new File(agentDir, "agent/conf/wrapper.conf"), 
							wrapperConfContent, StandardCharsets.UTF_8);
					
					Properties props = new Properties();
					props.setProperty("serverUrl", OneDev.getInstance(SettingService.class).getSystemSetting().getServerUrl());
					
					var token = new AgentToken();
					var value = token.generate();
					OneDev.getInstance(AgentTokenService.class).createOrUpdate(token);
					props.setProperty("agentToken", value);
					
					try (var os = new BufferedOutputStream(new FileOutputStream(new File(agentDir, "agent/conf/agent.properties")))) {
						String comment = "For a list of supported agent properties, please visit:\n" 
								+ OneDev.getInstance(OemService.class).getDocsite()
								+ "/administration-guide/agent-management#agent-propertiesenvironments";
						props.store(os, comment);
					}
					
					try (
							var is = Agent.class.getClassLoader().getResourceAsStream("agent/conf/logback.xml");
							var os = new BufferedOutputStream(new FileOutputStream(new File(agentDir, "agent/conf/logback.xml")))) {
                        assert is != null;
                        IOUtils.copy(is, os);
					}
					FileUtils.touchFile(new File(agentDir, "agent/conf/attributes.properties"));
					FileUtils.touchFile(new File(agentDir, "agent/logs/console.log"));
					
					Collection<String> agentLibs = OneDev.getInstance(AgentService.class).getAgentLibs();
					
					for (File file: requireNonNull(Bootstrap.getBootDir().listFiles())) {
						if (file.getName().startsWith("libwrapper-") 
								|| file.getName().startsWith("wrapper-") 
								|| file.getName().equals("wrapper.jar")) {
							FileUtils.copyFileToDirectory(file, new File(agentDir, "agent/boot"));
						}
					}
					
					for (File file: requireNonNull(Bootstrap.getBootDir().listFiles())) {
						if (agentLibs.contains(file.getName())) 
							FileUtils.copyFileToDirectory(file, new File(agentDir, "agent/lib/" + agentVersion));
					}
					for (File file: requireNonNull(Bootstrap.getLibDir().listFiles())) {
						if (agentLibs.contains(file.getName())) 
							FileUtils.copyFileToDirectory(file, new File(agentDir, "agent/lib/" + agentVersion));
					}

					if (fileName.endsWith("zip")) {
						File packageFile = new File(tempDir, fileName);
						ZipUtils.zip(agentDir, packageFile, "agent/boot/wrapper-*, agent/bin/*.sh");
						try (var is = new FileInputStream(packageFile)) {
							IOUtils.copy(is, attributes.getResponse().getOutputStream());
						}
					} else {
						try (var os = attributes.getResponse().getOutputStream()) {
							TarUtils.tar(agentDir, Sets.newHashSet("**"), Sets.newHashSet(),
									Sets.newHashSet("agent/boot/wrapper-*", "agent/bin/*.sh"),
									os, true);
						}
					}
				} finally {
					FileUtils.deletePath(tempDir);
				}
			}				
			
		});

		return response;
	}

}
