package org.bakimgunlugu.community;

import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Denetçi ekranı ve toplantılar. */
@RestController
@RequestMapping("/api/v1")
class ModerationController {
    private final Moderation moderation;
    private final Meetings meetings;
    private final Members members;

    ModerationController(Moderation moderation, Meetings meetings, Members members) {
        this.moderation = moderation;
        this.meetings = meetings;
        this.members = members;
    }

    @GetMapping("/moderation")
    Moderation.Queue queue(Member me) {
        return moderation.queue(me);
    }

    @PostMapping("/moderation/decisions")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void decide(Member me, @RequestBody Moderation.Decision input) {
        moderation.decide(me, input);
    }

    @PutMapping("/moderation/duty")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void startDuty(Member me) {
        moderation.setDuty(me, true);
    }

    @DeleteMapping("/moderation/duty")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void endDuty(Member me) {
        moderation.setDuty(me, false);
    }

    @GetMapping("/meetings")
    List<Meetings.View> meetings(Member me) {
        return meetings.list(me);
    }

    @PutMapping("/meetings/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void plan(Member me, @PathVariable UUID id, @RequestBody Meetings.NewMeeting input) {
        meetings.plan(me, id, input);
    }

    @PostMapping("/meetings/{id}/open")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void open(Member me, @PathVariable UUID id) {
        meetings.open(me, id);
    }

    @PostMapping("/meetings/{id}/end")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void end(Member me, @PathVariable UUID id) {
        meetings.end(me, id);
    }

    @PostMapping("/meetings/{id}/join")
    Meetings.Ticket join(Member me, @PathVariable UUID id) {
        return meetings.join(me, id);
    }

    @DeleteMapping("/meetings/{id}/people/{member}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void remove(Member me, @PathVariable UUID id, @PathVariable String member) {
        meetings.remove(me, id, members.find(member).orElseThrow(Refusal::missing));
    }
}
