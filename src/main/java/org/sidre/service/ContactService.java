package org.sidre.service;

public interface ContactService {

  boolean createContactRequest(String email, String subject, String message);

}
