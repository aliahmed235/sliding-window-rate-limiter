# Sliding Window Rate Limiter

Alice made three requests at **0s, 2s, and 4s**. She tries again at **9s** and **10s**. Predict which attempt gets a slot under the rule **three requests per client in any rolling ten seconds**.

![Two views of Alice's request timeline. At 9 seconds, all three earlier requests still count and the new request gets 429. At 10 seconds, the request from 0 seconds expires and the new request gets 200.](docs/rolling-window.svg)

At 9s, the limiter keeps the queue at `[0, 2, 4]` because rejected attempts never enter it. At 10s, the oldest entry reaches the left edge of the window and leaves. The queue goes from `[0, 2, 4]` to `[2, 4]` and finally to `[2, 4, 10]`.

## From an array problem to an API

The same operation powers both examples. **Keep track of what is still inside the window.**

| | Textbook sliding window | This rate limiter |
| --- | --- | --- |
| Fixed width | Three array elements | Ten seconds |
| What leaves | The element left behind by the index | Every timestamp whose age reaches ten seconds |
| What enters | The next element | The current timestamp if the request is accepted |
| What you compute | A value such as the sum | The number of slots already used |

In an array, sliding `[2, 1, 5]` one place to `[1, 5, 1]` means subtracting `2` and adding `1`. In the limiter, a new request moves the right edge to `now`. The left edge moves to `now - 10 seconds`, so a single move can expire several timestamps. A request at 9.9s still counts at 10.1s even though a fixed ten-second bucket would have reset.

## Follow a request through the code

```mermaid
flowchart TD
    request["GET /api/demo"] --> filter["RateLimitFilter reads X-Client-Id"]
    filter --> prune["tryAcquire removes expired timestamps"]
    prune --> quota{"Any slots left?"}
    quota -->|Yes| append["Append now to the client queue"]
    append --> success["DemoController returns 200"]
    quota -->|No| blocked["RateLimitFilter returns 429"]
```

The `while` loop in [`SlidingWindowRateLimiter.tryAcquire`](src/main/java/com/example/ratelimiter/SlidingWindowRateLimiter.java) removes timestamps at or before the left edge. The quota check then uses the size of what's left. Both run while the client's deque is locked:

```java
while (!requests.isEmpty() && now - requests.peekFirst() >= windowNanos) {
    requests.removeFirst();
}

if (requests.size() >= limit) {
    return false;
}
requests.addLast(now);
return true;
```

Each client gets its own `ArrayDeque<Long>`. Locking that deque makes the cleanup, count, and append one decision, so simultaneous requests can't both take the last slot. Each timestamp enters and leaves the deque at most once, giving **amortized O(1)** deque work per attempt and **O(limit)** timestamps per client.

<details>
<summary>Try it mentally. If Alice's next request arrives at 22s, what's left in the queue?</summary>

Before checking the quota, the loop removes `2`, `4`, and `10`. They're 20, 18, and 12 seconds old, respectively. The queue is empty, so the request passes and the queue becomes `[22]`.

</details>

[`RateLimiterApplication`](src/main/java/com/example/ratelimiter/RateLimiterApplication.java) sets the quota and uses `System.nanoTime()` for elapsed time. [`RateLimitFilter`](src/main/java/com/example/ratelimiter/RateLimitFilter.java) returns `400` for a missing or blank client ID. [`DemoController`](src/main/java/com/example/ratelimiter/DemoController.java) also serves a read-only snapshot of the active window.

## Reproduce it in Postman

Run the Java 17 and Spring Boot app from the repository directory:

```sh
mvn test
mvn spring-boot:run
```

Set the method to **GET** and add `X-Client-Id: alice` to both requests:

| URL | What to try |
| --- | --- |
| `http://127.0.0.1:8080/api/demo` | Hit **Send** four times in under ten seconds. Expect `200 → 200 → 200 → 429`. |
| `http://127.0.0.1:8080/api/demo/requests` | Inspect the queue before the first request expires. The response lists the three accepted entries, oldest first. Reading it uses zero slots. |

Look for `recordedCount` and `remaining` in the snapshot. Each entry shows the internal `timestampNanos`, its `ageMs`, and `expiresInMs`. After ten seconds without a new accepted request, the list empties. Change the header to `bob` to see a separate quota.

[`SlidingWindowRateLimiterTest`](src/test/java/com/example/ratelimiter/SlidingWindowRateLimiterTest.java) uses a controllable clock to test the exact expiry boundary without waiting. It also checks rejected attempts, queue snapshots, separate clients, and concurrent requests.

The demo binds to localhost and uses a caller-supplied ID for learning. In an authenticated API, use a verified client ID. Multiple app instances need a shared store and an atomic quota decision to enforce one common limit.
