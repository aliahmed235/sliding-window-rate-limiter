# Sliding Window Rate Limiter

A Java 17 and Spring Boot demo that allows **three requests per client in any rolling ten seconds**. Send requests to one endpoint, then use a second endpoint to see exactly which accepted timestamps are still using up the client's quota.

## How a sliding window becomes a rate limiter

In a classic array problem, a sliding window moves across a fixed number of elements. You remove the element that leaves and add the one that enters. Here the window has a fixed **duration**, and the number of timestamps inside it can change. On every new request, the right edge moves to the current time. The left edge is ten seconds earlier.

The timestamps still inside the window are the requests that count against the limit. If there are already three, the API returns `429 Too Many Requests`. Otherwise it accepts the request and records its timestamp. This implementation is an **exact sliding window log** because it keeps the timestamp of each accepted request in the window.

| Alice sends a request at | Timestamps that count before deciding | Result |
| --- | --- | --- |
| 0s | `[]` | `200`, record 0s |
| 2s | `[0]` | `200`, record 2s |
| 4s | `[0, 2]` | `200`, record 4s |
| 9s | `[0, 2, 4]` | `429`, record nothing |
| 10s | `[2, 4]` after the 0s entry expires | `200`, record 10s |

A timestamp expires when its age reaches exactly ten seconds. With fixed ten-second buckets, three requests at 9.9s and three more at 10.1s could all pass because the counter resets at 10s. With the rolling window, the first three are still in scope at 10.1s.

## How the code works

1. [`RateLimiterApplication`](src/main/java/com/example/ratelimiter/RateLimiterApplication.java) starts Spring Boot and creates one shared limiter with a quota of three and a window of ten seconds.
2. [`RateLimitFilter`](src/main/java/com/example/ratelimiter/RateLimitFilter.java) reads `X-Client-Id` for `/api/demo` and asks the limiter for a slot. It returns `400` for a missing or blank ID and `429` if the quota is full. Requests that pass reach the controller.
3. [`SlidingWindowRateLimiter.tryAcquire`](src/main/java/com/example/ratelimiter/SlidingWindowRateLimiter.java) uses a `ConcurrentHashMap` to find a client's `ArrayDeque<Long>`. It locks that client's deque while it removes expired timestamps from the front, checks the size, and appends the current time at the back if there is room.
4. [`DemoController`](src/main/java/com/example/ratelimiter/DemoController.java) serves the demo response and the queue snapshot. The snapshot shows only active timestamps, oldest first, and reading it uses zero slots.

The per-client lock keeps two simultaneous requests from both claiming the last slot. The limiter uses `System.nanoTime()` to measure elapsed time and accepts an injectable time source for tests. Each timestamp is added and removed at most once, so deque work is amortized **O(1)** per attempt. The deque stores at most **O(limit)** timestamps per client. A snapshot scans that client's deque.

## Run it

Use **JDK 17** and **Maven**. From the repository directory:

```sh
mvn test
mvn spring-boot:run
```

The demo listens on `127.0.0.1:8080`. In Postman, set the method to **GET** and add the header `X-Client-Id: alice` to both requests.

| URL | What you see |
| --- | --- |
| `http://127.0.0.1:8080/api/demo` | A normal request. Run it four times within ten seconds for `200, 200, 200, 429`. |
| `http://127.0.0.1:8080/api/demo/requests` | The current queue, the number of recorded requests, and the number of slots still available. |

Send one request to `/api/demo`, then inspect the queue for the same client before ten seconds pass. One possible response is:

```json
{
  "clientId": "alice",
  "limit": 3,
  "windowMs": 10000,
  "recordedCount": 1,
  "remaining": 2,
  "requests": [
    {
      "timestampNanos": 16755815129899,
      "ageMs": 1200,
      "expiresInMs": 8800
    }
  ]
}
```

`timestampNanos` is the stored reading from the monotonic clock. Use `ageMs` and `expiresInMs` to see how long each entry has been in the window and when it will expire. Change the header to `X-Client-Id: bob` to see an independent quota.

[The tests](src/test/java/com/example/ratelimiter/SlidingWindowRateLimiterTest.java) cover exact expiry, rejected requests, separate clients, queue snapshots, and concurrent requests. The expiry tests move a test clock forward so they can check the ten-second boundary without sleeping.

## Demo scope

The caller supplies the client ID for local testing. In an authenticated API, use a verified user or API key ID. The history lives in one application process and resets on restart. A deployment with several instances needs shared state and an atomic quota check to enforce one limit across them.
