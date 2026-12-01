package org.sidre.service;

import lombok.NonNull;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.PropertySource;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpStatusCode;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Service;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.util.UriComponentsBuilder;
import reactor.core.publisher.Mono;

import java.io.IOException;
import java.util.Map;
import java.util.Objects;

@Service
@PropertySource(value = "file:${envConfigDir:envConf/default/}search_index.properties")
@Slf4j
@RequiredArgsConstructor(onConstructor = @__(@Autowired))
public class ContactServiceImpl implements ContactService {

  private final WebClient webClient;
  private final @NonNull JavaMailSender mailSender;
  @Value("${search_index.support.channels.mail.enabled}")
  private boolean mailEnabled;
  @Value("${search_index.support.channels.mail.recipient}")
  private String mailRecipient;

  @Value("${search_index.support.channels.gitlab.service_desk.enabled}")
  private boolean gitlabServiceDeskEnabled;
  @Value("${search_index.support.channels.gitlab.service_desk.project_id}")
  private String gitlabServiceDeskProjectId;
  @Value("${search_index.support.channels.gitlab.api_url}")
  private String gitlabApiUrl;
  @Value("${search_index.support.channels.gitlab.token}")
  private String gitlabToken;

  @Override
  public boolean createContactRequest(String email, String subject, String message) {
    boolean anyChannelEnabled = mailEnabled || gitlabServiceDeskEnabled;
    if (!anyChannelEnabled) {
      log.warn("No contact channels enabled");
      return false;
    }
    boolean success = true;
    if (mailEnabled) {
      success = sendEmail(email, subject, message);
    }
    if (gitlabServiceDeskEnabled) {
      success = createGitlabServiceDeskIssue(email, subject, message) && success;
    }
    return success;
  }

  private boolean sendEmail(String email, String subject, String message) {
    var mailMessage = new SimpleMailMessage();
    mailMessage.setFrom(email);
    mailMessage.setTo(mailRecipient.split(","));
    mailMessage.setSubject(subject);
    mailMessage.setText(message);
    mailSender.send(mailMessage);
    return true;
  }

  private boolean createGitlabServiceDeskIssue(String email, String subject, String message) {
    var issuesApiUri = UriComponentsBuilder
      .fromUriString(gitlabApiUrl + "/projects/" + gitlabServiceDeskProjectId + "/issues")
      .queryParam("confidential", true)
      .queryParam("title", subject)
      .queryParam("description", message)
      .queryParam("labels", "support")
      .build().toUri();
    String issueId = webClient.post()
      .uri(issuesApiUri)
      .header("PRIVATE-TOKEN", gitlabToken)
      .retrieve()
      .onStatus(HttpStatusCode::isError, clientResponse -> Mono.error(new IOException("No successful result from Gitlab API " + clientResponse.statusCode().value())))
      .bodyToMono(new ParameterizedTypeReference<Map<String, Object>>(){})
      .map(json -> json.get("iid"))
      .filter(Objects::nonNull)
      .map(String::valueOf)
      .onErrorResume(IOException.class, e -> {
        log.warn(e.getMessage());
        return Mono.empty();
      })
      .block();
    if (issueId == null) {
      log.warn("Failed to create GitLab service desk issue");
      return false;
    }
    log.debug("Created issue {}", issueId);
    boolean convertToTicketNoteCreated = createGitlabIssueNote(issueId, "/convert_to_ticket " + email);
    boolean replyNoteCreated = createGitlabIssueNote(issueId, "Hey, thank you for your contact request. We will process your request shortly and will respond as soon as we can.");
    return convertToTicketNoteCreated && replyNoteCreated;
  }

  private boolean createGitlabIssueNote(String issueId, String note) {
    var noteApiUri = UriComponentsBuilder
      .fromUriString(gitlabApiUrl + "/projects/" + gitlabServiceDeskProjectId + "/issues/" + issueId + "/notes")
      .queryParam("body", note)
      .build().toUri();
    Map<String, Object> response = webClient.post()
      .uri(noteApiUri)
      .header("PRIVATE-TOKEN", gitlabToken)
      .retrieve()
      .onStatus(HttpStatusCode::isError, clientResponse -> {
        log.warn(clientResponse.toString());
        return Mono.error(new IOException("No successful result from Gitlab API " + clientResponse.statusCode().value()));
      })
      .bodyToMono(new ParameterizedTypeReference<Map<String, Object>>(){})
      .onErrorResume(IOException.class, e -> {
        log.warn(e.getMessage());
        return Mono.empty();
      })
      .block();
    if (response == null) {
      log.warn("Failed to create GitLab issue note");
      return false;
    }
    log.debug("Created note {}", response);
    return true;
  }
}
