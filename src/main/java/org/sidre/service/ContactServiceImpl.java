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
    if (gitlabServiceDeskEnabled) {
      String issueWebUrl = createGitlabServiceDeskIssue(email, subject, message);
      if (issueWebUrl == null) {
        success = false;
        message = "Note: failed to create GitLab issue for this support request\n\n" + message;
      } else {
        message = "Note: support request is handled in GitLab issue " + issueWebUrl + "\n\n" + message;
      }
    }
    if (mailEnabled) {
      success = sendEmail(email, subject, message) && success;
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

  private String createGitlabServiceDeskIssue(String email, String subject, String message) {
    var issuesApiUri = UriComponentsBuilder
      .fromUriString(gitlabApiUrl + "/projects/" + gitlabServiceDeskProjectId + "/issues")
      .queryParam("confidential", true)
      .queryParam("title", subject)
      .queryParam("description", message)
      .queryParam("labels", "support")
      .build().toUri();
    Map<String, Object> issueResponse = webClient.post()
      .uri(issuesApiUri)
      .header("PRIVATE-TOKEN", gitlabToken)
      .retrieve()
      .onStatus(HttpStatusCode::isError, clientResponse -> Mono.error(new IOException("No successful result from Gitlab API " + clientResponse.statusCode().value())))
      .bodyToMono(new ParameterizedTypeReference<Map<String, Object>>(){})
      .onErrorResume(IOException.class, e -> {
        log.warn(e.getMessage());
        return Mono.empty();
      })
      .block();
    String issueId = issueResponse == null ? null : Objects.toString(issueResponse.get("iid"), null);
    String issueWebUrl = issueResponse == null ? null : Objects.toString(issueResponse.get("web_url"), null);
    if (issueId == null) {
      log.warn("Failed to create GitLab service desk issue");
      return null;
    }
    log.debug("Created issue {}", issueId);
    boolean convertToTicketNoteCreated = createGitlabIssueNote(issueId, "/convert_to_ticket " + email);
    boolean replyNoteCreated = createGitlabIssueNote(issueId, "Hey, thank you for your contact request. We will process your request shortly and will respond as soon as we can.");
    if (!convertToTicketNoteCreated || !replyNoteCreated) {
      return null;
    }
    return issueWebUrl;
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
