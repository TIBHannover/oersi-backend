package org.sidre.controller;

import org.junit.jupiter.api.Test;
import org.sidre.ElasticsearchServicesMock;
import org.sidre.service.ContactService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ElasticsearchServicesMock
class ContactControllerTest {

  private static final String CONTACT_CONTROLLER_BASE_PATH = "/api/contact";

  @Autowired
  private MockMvc mvc;

  @MockitoBean
  private ContactService contactService;

  @Test
  void testPostContact() throws Exception {
    when(contactService.createContactRequest("testmail@test.org", "testsubject", "testmessage")).thenReturn(true);

    mvc.perform(post(CONTACT_CONTROLLER_BASE_PATH).contentType(MediaType.APPLICATION_JSON)
      .content("{\"email\": \"testmail@test.org\", \"message\": \"testmessage\", \"subject\": \"testsubject\"}"))
      .andExpect(status().isOk());

    verify(contactService).createContactRequest("testmail@test.org", "testsubject", "testmessage");
  }

  @Test
  void testPostContactReturnsFailureResponseWhenServiceFails() throws Exception {
    when(contactService.createContactRequest("testmail@test.org", "testsubject", "testmessage")).thenReturn(false);

    mvc.perform(post(CONTACT_CONTROLLER_BASE_PATH).contentType(MediaType.APPLICATION_JSON)
      .content("{\"email\": \"testmail@test.org\", \"message\": \"testmessage\", \"subject\": \"testsubject\"}"))
      .andExpect(status().isBadGateway());

    verify(contactService).createContactRequest("testmail@test.org", "testsubject", "testmessage");
  }
}
