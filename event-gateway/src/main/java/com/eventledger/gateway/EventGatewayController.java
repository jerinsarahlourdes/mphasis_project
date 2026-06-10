package com.eventledger.gateway;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping
public class EventGatewayController {

    private final EventGatewayService eventGatewayService;

    public EventGatewayController(EventGatewayService eventGatewayService) {
        this.eventGatewayService = eventGatewayService;
    }

    @PostMapping("/events")
    public ResponseEntity<EventResponse> submitEvent(@jakarta.validation.Valid @RequestBody EventRequest request) {
        EventGatewayService.SubmissionResult result = eventGatewayService.submitEvent(request);
        HttpStatus status = result.duplicate() ? HttpStatus.OK : HttpStatus.CREATED;
        return ResponseEntity.status(status).body(result.response());
    }

    @GetMapping("/events/{id}")
    public EventResponse getEvent(@PathVariable("id") String eventId) {
        return eventGatewayService.getEvent(eventId);
    }

    @GetMapping(value = "/events", params = "account")
    public List<EventResponse> listEvents(@RequestParam("account") String accountId) {
        return eventGatewayService.listEvents(accountId);
    }

    @GetMapping("/accounts/{accountId}/balance")
    public AccountBalanceResponse getBalance(@PathVariable String accountId) {
        return eventGatewayService.getBalance(accountId);
    }

    @GetMapping("/accounts/{accountId}")
    public AccountDetailsResponse getAccount(@PathVariable String accountId) {
        return eventGatewayService.getAccount(accountId);
    }
}
