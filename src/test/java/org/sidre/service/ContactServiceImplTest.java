package org.sidre.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ContactServiceImplTest {

  @Mock
  private WebClient webClient;
  @Mock
  private JavaMailSender mailSender;

  private ContactServiceImpl contactService;

  @BeforeEach
  void setUp() {
    contactService = new ContactServiceImpl(webClient, mailSender);
    ReflectionTestUtils.setField(contactService, "mailEnabled", false);
    ReflectionTestUtils.setField(contactService, "gitlabServiceDeskEnabled", false);
  }

  @Test
  void testSendEmailWhenMailChannelEnabled() {
    ReflectionTestUtils.setField(contactService, "mailEnabled", true);
    ReflectionTestUtils.setField(contactService, "mailRecipient", "support@example.org,ops@example.org");

    boolean success = contactService.createContactRequest("sender@example.org", "subject-1", "message-1");

    ArgumentCaptor<SimpleMailMessage> messageCaptor = ArgumentCaptor.forClass(SimpleMailMessage.class);
    verify(mailSender).send(messageCaptor.capture());
    SimpleMailMessage mailMessage = messageCaptor.getValue();
    assertEquals("sender@example.org", mailMessage.getFrom());
    assertArrayEquals(new String[]{"support@example.org", "ops@example.org"}, mailMessage.getTo());
    assertEquals("subject-1", mailMessage.getSubject());
    assertEquals("message-1", mailMessage.getText());
    assertTrue(success);
    verifyNoInteractions(webClient);
  }

  @Test
  void testCreateGitlabIssueAndNotesWhenServiceDeskEnabled() {
    ReflectionTestUtils.setField(contactService, "gitlabServiceDeskEnabled", true);
    ReflectionTestUtils.setField(contactService, "gitlabServiceDeskProjectId", "123");
    ReflectionTestUtils.setField(contactService, "gitlabApiUrl", "https://gitlab.example.org/api/v4");
    ReflectionTestUtils.setField(contactService, "gitlabToken", "token-123");

    WebClient.RequestBodyUriSpec requestBodyUriSpec = mock(WebClient.RequestBodyUriSpec.class);
    WebClient.ResponseSpec responseSpec = mock(WebClient.ResponseSpec.class);

    when(webClient.post()).thenReturn(requestBodyUriSpec);
    when(requestBodyUriSpec.uri(any(URI.class))).thenReturn(requestBodyUriSpec);
    when(requestBodyUriSpec.header(anyString(), anyString())).thenReturn(requestBodyUriSpec);
    when(requestBodyUriSpec.retrieve()).thenReturn(responseSpec);
    when(responseSpec.onStatus(any(), any())).thenReturn(responseSpec);
    when(responseSpec.bodyToMono(any(ParameterizedTypeReference.class)))
      .thenReturn(
        Mono.just(Map.of("iid", 42, "web_url", "https://gitlab.example.org/support/42")),
        Mono.just(Map.of("id", 1)),
        Mono.just(Map.of("id", 2))
      );

    boolean success = contactService.createContactRequest("sender@example.org", "subject-2", "message-2");

    verifyNoInteractions(mailSender);
    verify(webClient, times(3)).post();
    verify(requestBodyUriSpec, times(3)).header("PRIVATE-TOKEN", "token-123");

    ArgumentCaptor<URI> uriCaptor = ArgumentCaptor.forClass(URI.class);
    verify(requestBodyUriSpec, times(3)).uri(uriCaptor.capture());
    List<URI> uris = uriCaptor.getAllValues();

    assertEquals("/api/v4/projects/123/issues", uris.get(0).getPath());
    assertTrue(uris.get(0).getQuery().contains("confidential=true"));
    assertTrue(uris.get(0).getQuery().contains("title=subject-2"));
    assertTrue(uris.get(0).getQuery().contains("description=message-2"));
    assertTrue(uris.get(0).getQuery().contains("labels=support"));

    assertEquals("/api/v4/projects/123/issues/42/notes", uris.get(1).getPath());
    assertTrue(uris.get(1).getQuery().contains("convert_to_ticket"));

    assertEquals("/api/v4/projects/123/issues/42/notes", uris.get(2).getPath());
    String secondNoteQuery = URLDecoder.decode(uris.get(2).getQuery(), StandardCharsets.UTF_8);
    assertTrue(secondNoteQuery.contains("contact request"));
    assertTrue(secondNoteQuery.contains("process your request shortly"));
    assertTrue(success);
  }

  @Test
  void testReturnFailureWhenGitlabIssueCreationFails() {
    ReflectionTestUtils.setField(contactService, "gitlabServiceDeskEnabled", true);
    ReflectionTestUtils.setField(contactService, "gitlabServiceDeskProjectId", "123");
    ReflectionTestUtils.setField(contactService, "gitlabApiUrl", "https://gitlab.example.org/api/v4");
    ReflectionTestUtils.setField(contactService, "gitlabToken", "token-123");

    WebClient.RequestBodyUriSpec requestBodyUriSpec = mock(WebClient.RequestBodyUriSpec.class);
    WebClient.ResponseSpec responseSpec = mock(WebClient.ResponseSpec.class);

    when(webClient.post()).thenReturn(requestBodyUriSpec);
    when(requestBodyUriSpec.uri(any(URI.class))).thenReturn(requestBodyUriSpec);
    when(requestBodyUriSpec.header(anyString(), anyString())).thenReturn(requestBodyUriSpec);
    when(requestBodyUriSpec.retrieve()).thenReturn(responseSpec);
    when(responseSpec.onStatus(any(), any())).thenReturn(responseSpec);
    when(responseSpec.bodyToMono(any(ParameterizedTypeReference.class)))
      .thenReturn(Mono.error(new java.io.IOException("GitLab unavailable")));

    boolean success = contactService.createContactRequest("sender@example.org", "subject-fail", "message-fail");

    assertFalse(success);
    verifyNoInteractions(mailSender);
    verify(webClient, times(1)).post();
  }

  @Test
  void testDoNothingWhenAllChannelsDisabled() {
    boolean success = contactService.createContactRequest("sender@example.org", "subject-3", "message-3");
    assertFalse(success);
    verifyNoInteractions(mailSender, webClient);
  }
}
