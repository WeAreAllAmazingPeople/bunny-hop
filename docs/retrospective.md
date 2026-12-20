# Retrospective

Result/Outcome of the experiment

* In a record time the idea was proven to be viable; a MVP was generated
   * the decision to use or not use it => out of scope
* It showed that is straight forward to turn an architectural idea into executable code
   * The lead time between the base prompt to a usable result was approx. 1h
      * The cycle time / the actual invested time / the human-time during this phase was roughly 15 minutes 
   * For a disposable experiment, that is a reasonable time investment
      * Even without a usable outcome: the cost of a 15 minute investment (with a 1h time-to-result) is bearable
* It showed that there is no reason whatsoever to lower engineering standards during experimentation / brainstorming
   * XP best practices came for free; a test-first approach was suggested to the LLM
      * ⚠️ Important: The same language model was responsible for both the test AND the implementation. This is substandard. In future experimentations I'll take this one step further
   * Codequality and verification technics created guardrails that guide the LLM + enforce quality at a near-zero cost
      * The only path that was not explored initially (and purposely not added at the end) was fuzzy with ClusterFuzzLite
   * Documentation with architectural diagrams are a deliverable from the experiment, and are not to be ignored
* It showed that there is no need to lower SDLC standards during experimentation
   * This includes, but is not limited to:
      * CI with Github Actions
      * strong supply chain management, both in the CI itself (GH Actions) and the dependency management (Maven), and the deliverables (SBOM)
   * ⚠️ Most time was lost finetuning the SDLC setup: multiple hours were invested to reach the quality threshold in this regard
      * ❓Unlike the engineering practices, the initial prompt did not provide any hints regarding the SDLC expectations
   * ⚠️ Perfection is a rabbit hole: Expanding the experiment to be proven on every supported version of Java + Spring Boot + RabbitMQ was a good idea in itself, but the cost in time on GH Actions was not worth it in the end
      * So **keep being bold!**
      * Avoid waisting hours on perfection / on GH Actions ;)
   * Adding the quality & SDLC guardrails (OpenSSF Scorecard, CodeQL) was doable, but more time intensive compared to the engineering guardrails, as their improvements often required waiting for Github Actions
* 💡Adding features is almost too easy; this is feature creep on steroids
   * When it comes to the core idea, I succeeded to keep the priorities straight (only AMQP 1.0 while AMQP 0.9.1 remained out scope)
      * I guess the reason it was so easy to not throw it is, is because in the back of my head, I know adding it is just one prompt / one PR in the future. As the code was considered to be disposable / a by-product, it made no sense to waist an extra few minutes waiting on this prompt to finish
      * The visualisation is the 'accepted' scope creep, as supports and show the value of the idea
* 😢 Most time was lost with the nitty gritty details of Github Actions, and the reality of a live distributed system
   * AI might do many things, but it doesn't make time go faster or solve external problems
   * 💯 Using the harness to observe and fix the SDLC / Github Actions is a clear winner
   * Sculpting the SDLC into perfection is pure waist of time
   * Suggestions for future experimentations: Have stronger instructions/expectations, guardrails or a template repo ready with regards to the minimal SDLC requirement
      * The contrast with the engineering practices is very large => they came for free; but this is largely due to guardrails and expectations they enforce by themselves.
      * This is not the case for the SDLC setup - or how I approached the SDLC setup
   * A painful lesson learned:
      * The core lesson: Avoid things beyond your control (external dependencies) during experimentation
      * The practical lesson: Cache early, cache hard - avoid an unstable pipeline in experimentation due to external problems (the official Maven Repository in my case)
* Modern day frontier LLMs+harness (Opus5.5 + Claude) are a valuable tool in experimentation
   * Without LLM-support, this architectural idea would have stayed a whiteboard drawing or a powerpoint at best
   * Pitfalls:
      * the AI companion tries to do too much
         * when the LLM / harness bumps into an obstacle it often uses unconventional workarounds, instead of asking for a solutions (I do not want to end up hacking a major bank, just because DockerHub is not reachable from within a sandbox 😉)
      * As a human, it is hard to stop (just one more improvement)
         * The cost of perfection feels soooo low - but it is not
      * As a human, you go into waiting-mode, which is both frustrating and boring
         * 💡Next time I'll kindly request the LLM to first push to GH before running the tests locally, to avoid waiting twice on the same operation: parallel vs serial
* Not tested/not explored: AI-assisted pair or mob programming
   * ❓How can AI support multiple humans brainstorming? Which techniques can you use to cope with the 'waiting'
* Not tested/validated: During a workshop: Is a complete implementation of an architectural idea more valuable than whiteboard drawing?


Summary:

* AI is an amplifier, also for architectural ideas
* The outcome quality of single-shot prompts is sufficient to be usable
* Always mandate the highest standards - even in disposable experiments - no excuses
* Keep a strong focus on the core idea, do not get side-tracked
* A scaffold/documented non-fuctionals/... could allow help future experiments to keep the focus, to enforce the highest standards, without getting sidetracked by perfection and technical funetuning

## Appendix: the base prompt

```text
RabbitMQ 4 (& AMQP 1) are use concepts in a enterprise architecture.
Including them into a Spring Boot application appears to be trivial.

Yet verifying if the entire architecture, spanning multiple microservices communicating via multiple queue is still healthy is tricky.

Define a mechanism that check the health at:
1) at startup of a spring boot app
2) on regular intervals (a kinda ping or health check)
3) on request/on demand/adhoc

I know a Spring Boot app checks if it’s Rabbit queues correctly exist when it starts

I’m thinking more of a dynamic mechanism that sends an actual message from the spring boot app, to a rabbit queue, and this message is read & verified
Obviously: as these ‘test’ messages are passed through a live production system, they cannot interfere with the actual business messages / events flying around 

This functional heartbeat mechanism should allow for complex topologies, not just 1 spring microservice with 1 queue on 1 rabbit. Both for queues & streams.

Write the hell out of it!
Be a true XP hero!
Approach: write TDD - test first, no excuses 

Use JSpecify
Use NullAway
Use Spotbugs
Use Jacoco
Use mutation testing
Use archunit
Use TLA+
Use chaos monkey

Package your code in sound modules, with strong API boundaries. no spaghetti. Let John Ousterhout be your inspiration.

Start with your constitution first
Then Create the SPEC
Then Create tasks 
And ofcourse: Implement the tasks, one by one, in XP and TDD fashion with the tools and guardrails that have been listed

Document findings along the way
Create ADRs
Create documentation 
Create architectural diagrams 
Create a summary document & highlevel presentation 

You can ask *one* question before you GO 🚀
I’m looking forward to see the endresult tomorrow morning
```
