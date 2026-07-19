# Mobile API contract — intake / library extensions

Status as of 2026-07-18 (evening): **implemented on both sides.** The Android
app implements offline intake forms, the child media library
(set-as-profile / delete), staff country permissions, and the 18+
badge/filter. The matching backend now exists in the web repo working tree
(`rolf-childrens-home`, `src/app/api/mobile/v1/`): bootstrap payload
extensions plus the `intake/submit`, `media/assign`, and `media/delete`
routes below — pending review/commit/deploy. Until that deploys, phones
bootstrapping against production get an empty intake catalog and library
index (the app degrades gracefully). The Android DTOs in
`app/src/main/java/org/rolf/field/core/sync/api/Dtos.kt` are the contract
mirror; every addition is backward-compatible (new bootstrap fields default,
new endpoints are additive).

The app never needs service-role or Drive credentials — like the existing
media pipeline, all writes go through the authenticated mobile API, which
enforces staff role, device lease, and country scope server-side.

## 1. Bootstrap payload extensions (`POST /api/mobile/v1/bootstrap`)

Add to the existing response:

```jsonc
{
  // ...existing fields...
  "staff_role": "staff",            // "admin" | "staff" (from profiles.role).
                                    // Omitted → the app degrades to staff rules.
  "intake_templates": [             // ALL templates incl. inactive; the phone
    {                               //   evaluates eligibility offline.
      "id": "uuid",
      "title": "2026 Annual Intake",
      "country": "all",             // country name or "all"
      "status": "active",           // "active" | "inactive"
      "created_at": 1770000000000,  // epoch ms (same convention as updated_at)
      "questions": [
        {
          "id": "uuid",
          "question_text": "…",
          "field_type": "text",     // text|number|date|boolean|select|
                                    // media_photo|media_video|profile_photo|profile_video
          "choices": ["A", "B"],    // null except for select
          "sort_order": 0
        }
      ]
    }
  ],
  "progress_reports": [             // scoped to the children in the snapshot
    {
      "id": "uuid",
      "child_id": "uuid",
      "template_id": "uuid",
      "answers": [ { "question_id": "uuid", "answer_value": "…" } ]
    }
  ],
  "media": [                        // child_media index for snapshot children
    {
      "id": "uuid",
      "child_id": "uuid",
      "media_type": "photo",        // photo | video
      "usage_type": "library",      // profile_picture|profile_video|library|intake
      "filename": "KE-0001_….jpg",
      "created_at": 1770000000000
    }
  ]
}
```

## 2. `POST /api/mobile/v1/intake/submit` (new)

Server-side mirror of `saveIntakeFormAction` minus the Drive staging (mobile
media arrives via the existing media session flow) and minus face enrollment
(excluded on Android by policy).

Request:

```jsonc
{
  "device_installation_id": "uuid",
  "submissions": [
    {
      "op_id": "uuid",              // idempotency key
      "child_id": "uuid",           // server child id
      "template_id": "uuid",
      "answers": [                  // only the changed answers; upsert per question
        { "question_id": "uuid", "answer_value": "Grade 4" },
        { "question_id": "uuid", "answer_value": "<child_media uuid>" }  // media questions
      ]
    }
  ]
}
```

Response: `{ "results": [ { "op_id", "outcome": "applied" | "rejected", "reason"? } ] }`

Expected server behavior per submission (all as in the web action):
- Verify the caller may manage the child's country (admin, or staff with the
  country in `profiles.country`).
- Get-or-create the `progress_reports` row for (child, template) with
  `country` and `submitted_by`.
- Upsert `report_answers` on `(report_id, question_id)`.
- For `profile_photo` / `profile_video` questions whose answer is a
  `child_media` id: demote the previous profile media of that slot to
  `library`, set the new item's `usage_type`, and update
  `children.profile_photo` / `profile_video`.
- Append the `edit_log` entry and run `recalculate_profile_complete`.
- Media answers reference `child_media` ids the server already knows (either
  pre-existing or created by the mobile media `complete` endpoint). NOTE: the
  phone maps `media_photo`/`media_video` captures to usage `library`; if the
  web's `intake` usage label matters for reporting, set it in this handler
  when the answer's question is a media (non-profile) field.

## 3. `POST /api/mobile/v1/media/assign` (new)

Mirror of `setProfileMediaAction`.

Request: `{ "device_installation_id", "op_id", "child_id", "media_id", "media_type" }`
Response: `{ "applied": true }` (non-2xx error envelope otherwise)

Validations (return 403 `unauthorized` on failure, like the web action):
media exists, `child_media.child_id == child_id`,
`child_media.media_type == media_type`, caller may manage the child's country.
Then demote the old profile item of that slot to `library`, promote the new
one, and update `children.profile_photo`/`profile_video` +
`recalculate_profile_complete`.

## 4. `POST /api/mobile/v1/media/delete` (new)

Mirror of `deleteLibraryItemAction`.

Request: `{ "device_installation_id", "op_id", "media_id" }`
Response: `{ "applied": true }`

Behavior: country-permission check against the owning child; blank
`report_answers` rows whose `answer_value` is the media id; clear
`children.profile_photo`/`profile_video` if they point at it; move the Drive
file to system trash (best effort); delete the `child_media` row.

## 5. `POST /api/mobile/v1/media/complete` (existing — one requirement)

The response's `media_id` must be the created `child_media` row id. The app
uses it to resolve queued intake answers that reference the uploaded capture
and to file the item into the offline library index. (The mock already
behaves this way; confirm the real handler returns it.)

## Nice-to-haves (not blocking)

- **Thumbnails**: the offline library currently shows type/filename/date
  tiles because there is no authenticated mobile thumbnail endpoint. A
  `GET /api/mobile/v1/media/{id}/thumbnail` (auth: bearer + device header)
  would let the app cache small previews.
- **`intake` usage type over mobile media session**: the media session
  endpoint accepts `profile_picture|profile_video|library`. Accepting
  `intake` as well would let intake captures carry the same label the web
  writes.
