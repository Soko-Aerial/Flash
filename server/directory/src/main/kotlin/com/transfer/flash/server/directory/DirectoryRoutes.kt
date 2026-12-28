package com.transfer.flash.server.directory

import com.transfer.flash.core.hubprotocol.HubContract
import com.transfer.flash.core.hubprotocol.HubErrorCodes
import com.transfer.flash.core.hubprotocol.certs.DelegationCert
import com.transfer.flash.core.hubprotocol.relay.HubPrincipal
import com.transfer.flash.core.hubprotocol.rest.CreateDepartmentBody
import com.transfer.flash.core.hubprotocol.rest.CreateGroupBody
import com.transfer.flash.core.hubprotocol.rest.CreateGroupWithMembersBody
import com.transfer.flash.core.hubprotocol.rest.CreateGroupJoinLinkBody
import com.transfer.flash.core.hubprotocol.rest.GroupJoinLinkTarget
import com.transfer.flash.core.hubprotocol.rest.GroupJoinLinkToken
import com.transfer.flash.core.hubprotocol.rest.DepartmentDto
import com.transfer.flash.core.hubprotocol.rest.GroupDto
import com.transfer.flash.core.hubprotocol.rest.GroupMemberBody
import com.transfer.flash.core.hubprotocol.rest.HubDirectoryValues
import com.transfer.flash.core.hubprotocol.rest.HubRestCodec
import com.transfer.flash.core.hubprotocol.rest.JoinDecisionBody
import com.transfer.flash.core.hubprotocol.rest.JoinRequestBody
import com.transfer.flash.core.hubprotocol.rest.JoinRequestDto
import com.transfer.flash.core.hubprotocol.rest.JoinResponse
import com.transfer.flash.core.hubprotocol.rest.MeDto
import com.transfer.flash.core.hubprotocol.rest.MemberDto
import com.transfer.flash.core.hubprotocol.rest.OkResponse
import com.transfer.flash.core.hubprotocol.rest.PeoplePageDto
import com.transfer.flash.core.hubprotocol.rest.PersonDto
import com.transfer.flash.core.hubprotocol.rest.UpdateGroupBody
import com.transfer.flash.server.http.AuditSink
import com.transfer.flash.server.http.HubRateLimits
import com.transfer.flash.server.http.respondError
import com.transfer.flash.server.http.respondJson
import com.transfer.flash.server.http.receiveBoundedText
import com.transfer.flash.server.http.requirePrincipal
import com.transfer.flash.server.identity.HubIdentifiers.isValidEntityId
import com.transfer.flash.server.http.HubPrincipalResolver
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.application.call
import io.ktor.server.response.header
import io.ktor.server.routing.Route
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.put
import io.ktor.server.routing.route

/**
 * REST routes of the organisation directory. Every route needs an authenticated principal (the bearer token resolved
 * by [principalResolver], or the one the `HubApiGate` already resolved). The caller's device id, department and role
 * ALWAYS come from that principal, never from a query parameter, header or body (SEC-03): the legacy `X-Device-Id` and
 * `department` inputs are gone.
 *
 * - `GET  /api/v1/directory/me`: the caller's own identity and memberships ([MeDto]).
 * - `GET  /api/v1/directory/sync`: synchronisation stream of departments, members with statements and tombstones (Plan B).
 * - `GET  /api/v1/directory/groups`: groups visible to the caller (a hidden group exists only for its members).
 * - `GET  /api/v1/directory/members?departmentId=|groupId=`: members the caller may see, with their identity keys.
 * - `GET  /api/v1/directory/departments`: departments (member and group counts).
 * - `POST /api/v1/departments`, `POST /api/v1/groups`, `PUT|DELETE /api/v1/groups/{id}`: administration.
 * - `POST /api/v1/groups/members`: a group admin adds or removes a member.
 * - `POST /api/v1/groups/join-request`: ask to join (or join, for an open group).
 * - `GET  /api/v1/groups/join-requests?groupId=`, `POST .../decision`: a group admin handles the requests.
 *
 * Error text is a fixed sentence per status: a stranger probing ids can not tell a hidden group from a missing one.
 *
 * @param isOnline whether a device currently holds a relay connection (feeds `online` / `onlineCount`).
 * @param lookupMissLimiters this hub's per-device lookup limits; one instance per hub ([LookupMissLimiters]).
 */
fun Route.directoryRoutes(
    directory: OrganizationDirectory,
    principalResolver: HubPrincipalResolver,
    isOnline: (String) -> Boolean = directory::isOnline,
    audit: AuditSink = AuditSink.None,
    sealingKeys: SealingKeyLookup = SealingKeyLookup.None,
    limits: HubRateLimits = HubRateLimits.unlimited(),
    delegationChain: () -> List<DelegationCert> = { emptyList() },
    offlineGraceDays: () -> Int = { 30 },
    groupJoinLinks: HubGroupJoinLinks? = null,
    contactPolicy: ContactPolicy = directory.contactPolicy,
    isNameLocked: (String) -> Boolean = { false },
    lookupMissLimiters: LookupMissLimiters = LookupMissLimiters(),
) {
    route(HubContract.PATH_API) {
        route("/directory") {
            get("/sync") {
                val principal = call.requirePrincipal(principalResolver) ?: return@get
                if (!limits.directorySync.tryAcquire(principal.deviceId)) {
                    val retryAfter = limits.directorySync.retryAfterSeconds(principal.deviceId)
                    call.response.header(HttpHeaders.RetryAfter, retryAfter.toString())
                    call.respondError(HttpStatusCode.TooManyRequests, HubErrorCodes.ERR_RATE_LIMIT, "Too many directory sync requests")
                    return@get
                }

                val since = call.request.queryParameters["since"]?.toLongOrNull()
                    ?: call.request.queryParameters["sinceVersion"]?.toLongOrNull()
                    ?: 0L
                val epoch = call.request.queryParameters["epoch"]
                    ?: call.request.queryParameters["directoryEpoch"]
                val limit = call.request.queryParameters["limit"]?.toIntOrNull()
                    ?: call.request.queryParameters["pageSize"]?.toIntOrNull()
                    ?: 500
                val cursor = call.request.queryParameters["cursor"]

                val actor = principal.toActor()
                val chain = delegationChain()
                val page = try {
                    directory.getSyncPage(
                        since = since,
                        cursor = cursor,
                        limit = limit,
                        actor = actor,
                        activeDelegationChain = chain,
                        offlineGraceDays = offlineGraceDays().coerceIn(1, 365),
                        requestedEpoch = epoch,
                    )
                } catch (_: InvalidDirectoryCursorException) {
                    call.respondError(HttpStatusCode.BadRequest, HubErrorCodes.ERR_BAD_REQUEST, "The directory sync cursor is not valid.")
                    return@get
                }
                // Members without a signed statement cannot be trusted offline and are left out; say so (verifier defect 8).
                // SRV-06: the count of this request's page, not whichever sync ran last.
                call.response.header("X-Flash-Unsigned-Members", page.unsignedLeftOut.toString())
                call.respondJson(page.sync)
            }
            get("/me") {
                val principal = call.requirePrincipal(principalResolver) ?: return@get
                val actor = principal.toActor()
                val groups = directory.listGroups().filter { actor.deviceId in it.memberDeviceIds || actor.deviceId in it.adminDeviceIds }
                val member = directory.getDepartmentMember(principal.deviceId)
                call.respondJson(
                    MeDto(
                        deviceId = principal.deviceId,
                        role = actor.role.name,
                        departmentId = principal.departmentId.orEmpty(),
                        displayName = member?.displayName.orEmpty(),
                        groupIds = groups.map { it.id },
                        adminOfDepartments = directory.listDepartments().filter { principal.deviceId in it.adminDeviceIds }.map { it.id },
                        certSerial = principal.certSerial,
                        nameLocked = isNameLocked(principal.deviceId),
                    ),
                )
            }

            get("/groups") {
                val principal = call.requirePrincipal(principalResolver) ?: return@get
                val actor = principal.toActor()
                val visible = directory.listVisibleGroups(actor).filter { DirectoryVisibility.canSeeGroup(it, actor, directory) }
                call.respondJson(visible.map { it.toDto(actor, directory, isOnline) })
            }

            get("/people") {
                val principal = call.requirePrincipal(principalResolver) ?: return@get
                if (!limits.directoryPeople.tryAcquire(principal.deviceId)) {
                    val retryAfter = limits.directoryPeople.retryAfterSeconds(principal.deviceId)
                    call.response.header(HttpHeaders.RetryAfter, retryAfter.toString())
                    call.respondError(HttpStatusCode.TooManyRequests, HubErrorCodes.ERR_RATE_LIMIT, "Too many directory requests")
                    return@get
                }
                val actor = principal.toActor()
                val rawLimit = call.request.queryParameters["limit"]?.toIntOrNull()
                if (call.request.queryParameters["limit"] != null && rawLimit == null) {
                    call.respondError(HttpStatusCode.BadRequest, HubErrorCodes.ERR_BAD_REQUEST, MESSAGE_BAD_REQUEST)
                    return@get
                }
                val limit = DirectoryPrivacy.clampLimit(rawLimit)
                val rawQ = call.request.queryParameters["q"]
                if (rawQ != null && rawQ.length > DirectoryPrivacy.PEOPLE_MAX_QUERY_CHARS) {
                    call.respondError(HttpStatusCode.BadRequest, HubErrorCodes.ERR_BAD_REQUEST, MESSAGE_BAD_REQUEST)
                    return@get
                }
                val q = DirectoryPrivacy.cleanQuery(rawQ ?: "")
                if (rawQ != null && q == null) {
                    call.respondError(HttpStatusCode.BadRequest, HubErrorCodes.ERR_BAD_REQUEST, MESSAGE_BAD_REQUEST)
                    return@get
                }
                val departmentId = call.request.queryParameters["departmentId"]?.take(128)
                if (departmentId != null && departmentId.isNotBlank()) {
                    val dept = directory.getDepartment(departmentId)
                    if (dept != null && !DirectoryVisibility.canSeeDepartment(dept, actor)) {
                        // A hidden department is indistinguishable from a missing one for outsiders.
                        call.respondJson(PeoplePageDto(emptyList(), null))
                        return@get
                    }
                }
                val cursorRaw = call.request.queryParameters["cursor"]
                if (!cursorRaw.isNullOrBlank() && DirectoryPrivacy.decodeCursor(cursorRaw) == null) {
                    call.respondError(HttpStatusCode.BadRequest, HubErrorCodes.ERR_BAD_REQUEST, MESSAGE_BAD_REQUEST)
                    return@get
                }
                val cursor = DirectoryPrivacy.decodeCursor(cursorRaw)
                // Minimum query length 2 for non-empty search (plan §Beyond-4); empty means list.
                if (!q.isNullOrEmpty() && q.length < 2) {
                    call.respondError(HttpStatusCode.BadRequest, HubErrorCodes.ERR_BAD_REQUEST, MESSAGE_BAD_REQUEST)
                    return@get
                }
                // DIR-01: the cursor is applied inside the store, before the cut, so page N+1 starts where page N ended.
                val afterCursor = directory.searchPeople(
                    actor, q ?: "", departmentId, limit + 1,
                    afterFoldedName = cursor?.foldedName, afterDeviceId = cursor?.deviceId,
                )
                val page = afterCursor.take(limit)
                val next = if (afterCursor.size > limit && page.isNotEmpty()) {
                    val last = page.last()
                    DirectoryPrivacy.encodeCursor(last.displayName.lowercase(), last.deviceId)
                } else null
                // Server log hygiene: no names in logs (the audit records counts only).
                audit.record(principal.deviceId, "directory.people.list", "rows=${page.size}")
                call.respondJson(
                    PeoplePageDto(
                        people = page.map { it.toPersonDto(actor, directory, isOnline) },
                        nextCursor = next,
                    ),
                )
            }

            get("/people/{deviceId}") {
                val principal = call.requirePrincipal(principalResolver) ?: return@get
                val actor = principal.toActor()
                val target = call.parameters["deviceId"].orEmpty().take(128)
                if (target.isBlank() || !DirectoryVisibility.canLookupMember(actor, target)) {
                    call.respondNotFound()
                    return@get
                }
                val missLimiter = lookupMissLimiters.forDevice(principal.deviceId)
                val member = directory.getDepartmentMember(target)
                val policyAllows = member == null || contactPolicy.mayContact(actor.deviceId, target)
                val visibleMember = if (member != null && policyAllows &&
                    (DirectoryVisibility.canListMember(actor, member, directory) ||
                        member.deviceId == actor.deviceId ||
                        DirectoryVisibility.canLookupMember(actor, target))
                ) member else null
                if (visibleMember == null) {
                    if (!missLimiter.check(principal.deviceId, true)) {
                        audit.record(principal.deviceId, "directory.lookup.missburst", "misses>=10/min")
                        val retryAfter = limits.directoryPeople.retryAfterSeconds(principal.deviceId)
                        call.response.header(HttpHeaders.RetryAfter, retryAfter.toString())
                        call.respondError(HttpStatusCode.TooManyRequests, HubErrorCodes.ERR_RATE_LIMIT, "Too many directory requests")
                        return@get
                    }
                    call.respondNotFound()
                    return@get
                }
                if (!missLimiter.check(principal.deviceId, false)) {
                    call.respondError(HttpStatusCode.TooManyRequests, HubErrorCodes.ERR_RATE_LIMIT, "Too many directory requests")
                    return@get
                }
                val dept = directory.getDepartment(visibleMember.departmentId)
                val maySeeDept = dept == null || DirectoryVisibility.canSeeDepartment(dept, actor) || visibleMember.deviceId == actor.deviceId
                audit.record(principal.deviceId, "directory.lookup.hit", "hit=1")
                call.respondJson(
                    PersonDto(
                        deviceId = visibleMember.deviceId,
                        displayName = visibleMember.displayName,
                        departmentId = if (maySeeDept) visibleMember.departmentId else "",
                        departmentName = if (maySeeDept) (dept?.name.orEmpty()) else "",
                        role = visibleMember.role.name,
                        online = if (DirectoryVisibility.presenceVisible(actor, visibleMember, directory)) isOnline(visibleMember.deviceId) else null,
                    ),
                )
            }

            get("/members") {
                val principal = call.requirePrincipal(principalResolver) ?: return@get
                val actor = principal.toActor()
                val groupId = call.request.queryParameters["groupId"]
                if (groupId != null) {
                    val group = directory.getGroup(groupId)
                    if (group == null || !directory.canSee(group, actor) || !directory.canSeeMembers(group, actor)) {
                        call.respondNotFound()
                        return@get
                    }
                    val members = group.memberDeviceIds.mapNotNull { directory.getDepartmentMember(it) }
                    call.respondJson(members.withSealing(sealingKeys, isOnline, actor, directory, contactPolicy))
                    return@get
                }
                val targetDeviceId = call.request.queryParameters["deviceId"]
                if (targetDeviceId != null) {
                    val target = targetDeviceId.trim().take(128)
                    // SRV-01: the same miss limit and audit as /people/{deviceId}; this route also returns sealing keys, so it
                    // must not be the cheaper way to enumerate device ids.
                    val missLimiter = lookupMissLimiters.forDevice(principal.deviceId)
                    suspend fun miss() {
                        if (!missLimiter.check(principal.deviceId, true)) {
                            audit.record(principal.deviceId, "directory.lookup.missburst", "misses>=10/min")
                            val retryAfter = limits.directoryPeople.retryAfterSeconds(principal.deviceId)
                            call.response.header(HttpHeaders.RetryAfter, retryAfter.toString())
                            call.respondError(HttpStatusCode.TooManyRequests, HubErrorCodes.ERR_RATE_LIMIT, "Too many directory requests")
                        } else {
                            call.respondNotFound()
                        }
                    }
                    val member = if (target.isBlank()) null else directory.getDepartmentMember(target)
                    if (member == null) {
                        miss()
                        return@get
                    }
                    val policyAllows = contactPolicy.mayContact(actor.deviceId, target)
                    val sharedGroup = !policyAllows && contactPolicy.shareHubGroup(actor.deviceId, target)
                    if (!policyAllows && !sharedGroup) {
                        miss()
                        return@get
                    }
                    if (!missLimiter.check(principal.deviceId, false)) {
                        call.respondError(HttpStatusCode.TooManyRequests, HubErrorCodes.ERR_RATE_LIMIT, "Too many directory requests")
                        return@get
                    }
                    audit.record(principal.deviceId, "directory.lookup.hit", "hit=1")
                    if (sharedGroup) {
                        // Q2b / ERROR-1096: return ONLY sealing key + identity binding, never department or profile fields.
                        call.respondJson(listOf(member.toGroupRedactedMemberDto(sealingKeys)))
                        return@get
                    }
                    val dept = directory.getDepartment(member.departmentId)
                    val maySeeDept = dept == null || DirectoryVisibility.canSeeDepartment(dept, actor) || member.deviceId == actor.deviceId
                    val keys = sealingKeys.lookup(listOf(member.deviceId))
                    val showPresence = DirectoryVisibility.presenceVisible(actor, member, directory)
                    call.respondJson(
                        listOf(
                            MemberDto(
                                deviceId = member.deviceId,
                                departmentId = if (maySeeDept) member.departmentId else "",
                                displayName = member.displayName,
                                role = member.role.name,
                                online = showPresence && isOnline(member.deviceId),
                                subjectPublicKey = member.subjectPublicKey,
                                sealingPublicKey = keys[member.deviceId]?.publicKey,
                                sealingSignature = keys[member.deviceId]?.signature,
                            ),
                        ),
                    )
                    return@get
                }
                val departmentId = call.request.queryParameters["departmentId"] ?: principal.departmentId
                if (departmentId.isNullOrBlank()) {
                    call.respondError(HttpStatusCode.BadRequest, HubErrorCodes.ERR_BAD_REQUEST, MESSAGE_NEEDS_SCOPE)
                    return@get
                }
                val dept = directory.getDepartment(departmentId)
                // A2: old scoping stays for old clients, plus any non-hidden department is listable org-wide.
                // A hidden (or missing) department outside the caller's scope answers like the old 403/404
                // contract: 403 when the department exists but is not visible, 404-safe via canSee below.
                val legacyAllowed = actor.isOrgAdmin || principal.departmentId == departmentId ||
                    (dept != null && principal.deviceId in dept.adminDeviceIds)
                val orgWideAllowed = dept != null && !dept.hidden && DirectoryVisibility.canSeeDepartment(dept, actor)
                if (!legacyAllowed && !orgWideAllowed) {
                    if (dept == null || dept.hidden) {
                        // A hidden department — and a missing id — are indistinguishable for outsiders:
                        // same status, same body (no existence oracle).
                        call.respondNotFound()
                    } else {
                        call.respondForbidden()
                    }
                    return@get
                }
                val scoped = directory.listDepartmentMembers(departmentId)
                    .filter { DirectoryVisibility.canListMember(actor, it, directory) }
                call.respondJson(scoped.withPrivacy(sealingKeys, isOnline, actor, directory, contactPolicy))
            }

            get("/departments") {
                val principal = call.requirePrincipal(principalResolver) ?: return@get
                val actor = principal.toActor()
                // A2 (option C): every department the actor canSeeDepartment, org-wide for non-hidden.
                // Counts of hidden departments are zeroed for outsiders (never reveal the number);
                // non-hidden departments show counts. Deviation from the plan's "null" recorded in the
                // A2 report: DepartmentDto counts are non-null Ints on the wire, so 0 keeps old clients working.
                val visible = directory.listDepartments().filter { DirectoryVisibility.canSeeDepartment(it, actor) }
                val (memberCounts, groupCounts) = directory.departmentCounts()
                call.respondJson(visible.map { it.toPrivacyDto(actor, memberCounts, groupCounts) })
            }
        }

        // POST /api/v1/departments
        post("/departments") {
            val principal = call.requirePrincipal(principalResolver) ?: return@post
            val body = call.receiveBody<CreateDepartmentBody>() ?: return@post
            if (!isValidEntityId(body.id)) {
                call.respondError(HttpStatusCode.BadRequest, HubErrorCodes.ERR_BAD_REQUEST, MESSAGE_BAD_ID)
                return@post
            }
            call.guarded {
                val dept = directory.createDepartment(body.id, body.name, body.adminDeviceIds, principal.toActor())
                audit.record(principal.deviceId, "directory.department.create", "id=${dept.id}")
                call.respondJson(dept.toDto(directory), HttpStatusCode.Created)
            }
        }

        route("/groups") {
            // POST /api/v1/groups
            post {
                val principal = call.requirePrincipal(principalResolver) ?: return@post
                val body = call.receiveBody<CreateGroupBody>() ?: return@post
                val visibility = parseVisibility(body.visibility)
                val joinMode = parseJoinMode(body.joinMode)
                if (!isValidEntityId(body.id) || visibility == null || joinMode == null) {
                    call.respondError(HttpStatusCode.BadRequest, HubErrorCodes.ERR_BAD_REQUEST, MESSAGE_BAD_ID)
                    return@post
                }
                call.guarded {
                    val actor = principal.toActor()
                    val group = directory.createGroup(body.id, body.name, body.departmentId, visibility, joinMode, body.adminDeviceIds, actor)
                    audit.record(principal.deviceId, "directory.group.create", "id=${group.id} department=${group.departmentId}")
                    call.respondJson(group.toDto(actor, directory, isOnline), HttpStatusCode.Created)
                }
            }

            post("/create-with-members") {
                val principal = call.requirePrincipal(principalResolver) ?: return@post
                val body = call.receiveBody<CreateGroupWithMembersBody>() ?: return@post
                if (!isValidEntityId(body.id)) {
                    call.respondError(HttpStatusCode.BadRequest, HubErrorCodes.ERR_BAD_REQUEST, MESSAGE_BAD_ID)
                    return@post
                }
                call.guarded {
                    val actor = principal.toActor()
                    val group = directory.createGroup(
                        id = body.id,
                        name = body.name,
                        departmentId = body.departmentId,
                        visibility = GroupVisibility.LISTED,
                        joinMode = JoinMode.REQUEST_APPROVAL,
                        adminDeviceIds = emptyList(),
                        actor = actor,
                        initialMembers = body.memberDeviceIds,
                    )
                    audit.record(principal.deviceId, "directory.group.create", "id=${group.id} department=${group.departmentId}")
                    call.respondJson(group.toDto(actor, directory, isOnline), HttpStatusCode.Created)
                }
            }

            // PUT /api/v1/groups/{id}
            put("/{id}") {
                val principal = call.requirePrincipal(principalResolver) ?: return@put
                val id = call.parameters["id"].orEmpty()
                val body = call.receiveBody<UpdateGroupBody>() ?: return@put
                val visibility = body.visibility?.let { parseVisibility(it) ?: return@put call.respondError(HttpStatusCode.BadRequest, HubErrorCodes.ERR_BAD_REQUEST, MESSAGE_BAD_ID) }
                val joinMode = body.joinMode?.let { parseJoinMode(it) ?: return@put call.respondError(HttpStatusCode.BadRequest, HubErrorCodes.ERR_BAD_REQUEST, MESSAGE_BAD_ID) }
                call.guarded {
                    val actor = principal.toActor()
                    hideFromStrangers(directory, id, actor)
                    val before = directory.getGroup(id) ?: throw DirectoryNotFoundException("group")
                    if (!directory.canManage(before, actor)) throw SecurityException("You may not change this group.")
                    val revokeLinkId = body.revokeLinkId?.trim()?.takeIf { it.isNotEmpty() }
                    if (!body.revokeJoinLinks && revokeLinkId != null) {
                        val links = groupJoinLinks
                        if (links == null || !links.belongsToGroup(id, revokeLinkId)) {
                            throw DirectoryNotFoundException("join link")
                        }
                    }
                    var group = directory.updateGroup(id, body.name, visibility, joinMode, actor)
                    if (group.visibility != before.visibility || group.joinMode != before.joinMode) {
                        groupJoinLinks?.revokeAllForGroup(id, principal.deviceId)
                    }
                    if (body.revokeJoinLinks) {
                        group = directory.rotateJoinLinkRevision(id, actor)
                        groupJoinLinks?.revokeAllForGroup(id, principal.deviceId)
                    } else if (revokeLinkId != null) {
                        if (groupJoinLinks?.revokeLink(id, revokeLinkId, principal.deviceId) == true) {
                            audit.record(principal.deviceId, "directory.group.join_link.revoke", "group=$id link=$revokeLinkId")
                        }
                    }
                    audit.record(principal.deviceId, "directory.group.update", "id=$id")
                    call.respondJson(group.toDto(actor, directory, isOnline))
                }
            }

            // DELETE /api/v1/groups/{id}
            delete("/{id}") {
                val principal = call.requirePrincipal(principalResolver) ?: return@delete
                val id = call.parameters["id"].orEmpty()
                call.guarded {
                    val actor = principal.toActor()
                    hideFromStrangers(directory, id, actor)
                    directory.deleteGroup(id, actor)
                    groupJoinLinks?.revokeAllForGroup(id, principal.deviceId)
                    audit.record(principal.deviceId, "directory.group.delete", "id=$id")
                    call.respondJson(OkResponse())
                }
            }

            // POST /api/v1/groups/members
            post("/members") {
                val principal = call.requirePrincipal(principalResolver) ?: return@post
                val body = call.receiveBody<GroupMemberBody>() ?: return@post
                call.guarded {
                    val actor = principal.toActor()
                    hideFromStrangers(directory, body.groupId, actor)
                    val group = if (body.add) {
                        directory.addMemberToGroup(body.groupId, body.deviceId, actor)
                    } else {
                        directory.removeMemberFromGroup(body.groupId, body.deviceId, actor)
                    }
                    audit.record(principal.deviceId, if (body.add) "directory.group.member.add" else "directory.group.member.remove", "group=${group.id} device=${body.deviceId}")
                    call.respondJson(group.toDto(actor, directory, isOnline))
                }
            }

            post("/join-links") {
                val principal = call.requirePrincipal(principalResolver) ?: return@post
                if (!limits.joinLinks.tryAcquire(principal.deviceId)) {
                    val retryAfter = limits.joinLinks.retryAfterSeconds(principal.deviceId)
                    call.response.header(HttpHeaders.RetryAfter, retryAfter.toString())
                    return@post call.respondError(HttpStatusCode.TooManyRequests, HubErrorCodes.ERR_RATE_LIMIT, "Too many join link requests")
                }
                val links = groupJoinLinks ?: return@post call.respondError(
                    HttpStatusCode.ServiceUnavailable, HubErrorCodes.ERR_INTERNAL, "Group join links are unavailable.",
                )
                val body = call.receiveBody<CreateGroupJoinLinkBody>() ?: return@post
                if (body.maxUses != null && body.maxUses!! <= 0) {
                    return@post call.respondError(HttpStatusCode.BadRequest, HubErrorCodes.ERR_BAD_REQUEST, "maxUses must be positive.")
                }
                val group = directory.getGroup(body.groupId)
                if (group == null || !directory.canManage(group, principal.toActor())) {
                    return@post call.respondNotFound()
                }
                if (group.visibility == GroupVisibility.HIDDEN || group.joinMode == JoinMode.ADMIN_ONLY) {
                    return@post call.respondError(HttpStatusCode.Forbidden, HubErrorCodes.ERR_FORBIDDEN, "This group requires a direct member assignment.")
                }
                val token = links.issue(group, issuerDeviceId = principal.deviceId, maxUses = body.maxUses)
                audit.record(principal.deviceId, "directory.group.join_link.create", "group=${group.id}")
                call.respondJson(GroupJoinLinkToken(token), HttpStatusCode.Created)
            }
            post("/join-links/resolve") {
                val principal = call.requirePrincipal(principalResolver) ?: return@post
                if (!limits.joinLinks.tryAcquire(principal.deviceId)) {
                    val retryAfter = limits.joinLinks.retryAfterSeconds(principal.deviceId)
                    call.response.header(HttpHeaders.RetryAfter, retryAfter.toString())
                    return@post call.respondError(HttpStatusCode.TooManyRequests, HubErrorCodes.ERR_RATE_LIMIT, "Too many join link requests")
                }
                val links = groupJoinLinks ?: return@post call.respondError(
                    HttpStatusCode.ServiceUnavailable, HubErrorCodes.ERR_INTERNAL, "Group join links are unavailable.",
                )
                val body = call.receiveBody<GroupJoinLinkToken>() ?: return@post
                val actor = principal.toActor()
                val group = links.resolve(body.token, directory, callerDeviceId = principal.deviceId) { candidate ->
                    directory.canSee(candidate, actor) && DirectoryVisibility.canSeeGroup(candidate, actor, directory)
                }
                if (group == null) {
                    return@post call.respondNotFound()
                }
                call.respondJson(GroupJoinLinkTarget(group.id, group.name))
            }

            // POST /api/v1/groups/join-request
            post("/join-request") {
                val principal = call.requirePrincipal(principalResolver) ?: return@post
                val body = call.receiveBody<JoinRequestBody>() ?: return@post
                if (body.groupId.isBlank()) {
                    call.respondError(HttpStatusCode.BadRequest, HubErrorCodes.ERR_BAD_REQUEST, MESSAGE_BAD_ID)
                    return@post
                }
                when (val result = directory.requestJoinGroup(body.groupId, principal.deviceId, principal.departmentId, body.message)) {
                    is JoinRequestResult.Joined -> {
                        audit.record(principal.deviceId, "directory.group.join", "group=${result.group.id}")
                        call.respondJson(
                            JoinResponse(status = HubDirectoryValues.JOIN_STATUS_JOINED, groupId = result.group.id, name = result.group.name),
                            HttpStatusCode.OK,
                        )
                    }
                    is JoinRequestResult.Pending -> {
                        audit.record(principal.deviceId, "directory.group.join.request", "group=${body.groupId} request=${result.request.id}")
                        call.respondJson(
                            JoinResponse(status = HubDirectoryValues.JOIN_STATUS_PENDING, groupId = body.groupId, requestId = result.request.id),
                            HttpStatusCode.Accepted,
                        )
                    }
                    is JoinRequestResult.Rejected -> call.respondJson(
                        JoinResponse(status = HubDirectoryValues.JOIN_STATUS_REJECTED, groupId = body.groupId, reason = result.reason),
                        HttpStatusCode.Forbidden,
                    )
                }
            }

            // GET /api/v1/groups/join-requests?groupId=
            get("/join-requests") {
                val principal = call.requirePrincipal(principalResolver) ?: return@get
                val actor = principal.toActor()
                val groupId = call.request.queryParameters["groupId"].orEmpty()
                val group = directory.getGroup(groupId)
                if (group == null || !directory.canSee(group, actor)) {
                    call.respondNotFound()
                    return@get
                }
                if (!directory.canManage(group, actor)) {
                    call.respondForbidden()
                    return@get
                }
                call.respondJson(
                    directory.listPendingJoinRequests(groupId).map {
                        JoinRequestDto(
                            requestId = it.id,
                            groupId = it.groupId,
                            deviceId = it.deviceId,
                            displayName = directory.getDepartmentMember(it.deviceId)?.displayName.orEmpty(),
                            requestedAt = it.timestampMs,
                            message = it.message,
                        )
                    },
                )
            }

            // POST /api/v1/groups/join-requests/decision
            post("/join-requests/decision") {
                val principal = call.requirePrincipal(principalResolver) ?: return@post
                val body = call.receiveBody<JoinDecisionBody>() ?: return@post
                call.guarded {
                    val actor = principal.toActor()
                    val request = directory.getJoinRequest(body.requestId) ?: throw DirectoryNotFoundException("request")
                    hideFromStrangers(directory, request.groupId, actor)
                    val group = if (body.approve) {
                        directory.approveJoinRequest(body.requestId, actor)
                    } else {
                        directory.rejectJoinRequest(body.requestId, actor)
                        directory.getGroup(request.groupId)
                    }
                    audit.record(principal.deviceId, if (body.approve) "directory.join.approve" else "directory.join.reject", "request=${body.requestId} group=${request.groupId} device=${request.deviceId}")
                    // The contract (docs/protocol.md, ADR-124) answers a decision with a JoinResponse, the shape the
                    // client already decodes: JOINED for an approval, REJECTED for a refusal.
                    call.respondJson(
                        JoinResponse(
                            status = if (body.approve) HubDirectoryValues.JOIN_STATUS_JOINED else HubDirectoryValues.JOIN_STATUS_REJECTED,
                            groupId = request.groupId,
                            name = group?.name,
                            requestId = request.id,
                            reason = if (body.approve) null else body.reason?.take(256),
                        ),
                    )
                }
            }
        }
    }
}

/** The directory identity of an authenticated device: its role and department come from the hub-signed certificate. */
internal fun HubPrincipal.toActor(): DirectoryActor = DirectoryActor(
    deviceId = deviceId,
    departmentId = departmentId,
    role = when (com.transfer.flash.core.hubprotocol.certs.HubRoles.toDirectoryRole(role)) {
        "ORG_ADMIN" -> MemberRole.ORG_ADMIN
        "DEPT_ADMIN" -> MemberRole.DEPT_ADMIN
        else -> MemberRole.MEMBER
    },
)

/** A group a non-member may not see is reported as missing, exactly like an unknown id. */
private fun hideFromStrangers(directory: OrganizationDirectory, groupId: String, actor: DirectoryActor) {
    val group = directory.getGroup(groupId)
    if (group == null || !directory.canSee(group, actor)) throw DirectoryNotFoundException("group")
}

/**
 * One miss limiter per device for the single lookup (A2 §3.3.2: 60/min total, 10/min misses). One instance per hub (M3,
 * MASTER-MULTITENANT-PLAN §7.6): a master runs many hubs in one JVM, and one hub's devices must not use up or reset
 * another hub's limits. The runtime builds it in `HubServices.build`.
 */
class LookupMissLimiters(
    private val maxEntries: Int = MAX_LOOKUP_LIMITERS,
    private val newLimiter: () -> DirectoryPrivacy.LookupMissLimiter = { DirectoryPrivacy.LookupMissLimiter() },
) {
    // SRV-07 (review 2026-12-17): least recently used goes first. Clearing the whole map at the bound gave every device,
    // an enumerator included, a fresh miss budget whenever one new device arrived.
    private val limiters = object : LinkedHashMap<String, DirectoryPrivacy.LookupMissLimiter>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, DirectoryPrivacy.LookupMissLimiter>): Boolean =
            size > maxEntries
    }

    init {
        require(maxEntries >= 1) { "maxEntries must be at least 1" }
    }

    /** Devices with a limiter now (tests and diagnostics). */
    val size: Int get() = synchronized(limiters) { limiters.size }

    fun forDevice(deviceId: String): DirectoryPrivacy.LookupMissLimiter {
        // SEC-D16-02: one entry per device that ever looked someone up; bounded so the map can not grow without limit.
        return synchronized(limiters) { limiters.getOrPut(deviceId) { newLimiter() } }
    }

    companion object {
        const val MAX_LOOKUP_LIMITERS: Int = 20_000
    }
}

private fun DepartmentMember.toPersonDto(actor: DirectoryActor, directory: OrganizationDirectory, isOnline: (String) -> Boolean): PersonDto {
    val dept = directory.getDepartment(departmentId)
    val maySeeDept = dept == null || DirectoryVisibility.canSeeDepartment(dept, actor) || deviceId == actor.deviceId
    return PersonDto(
        deviceId = deviceId,
        displayName = displayName,
        departmentId = if (maySeeDept) departmentId else "",
        departmentName = if (maySeeDept) (dept?.name.orEmpty()) else "",
        role = role.name,
        online = if (DirectoryVisibility.presenceVisible(actor, this, directory)) isOnline(deviceId) else null,
    )
}

/** Runs [block], turning the directory's failures into the contract's fixed error responses. */
private suspend fun ApplicationCall.guarded(block: suspend () -> Unit) {
    try {
        block()
    } catch (_: DirectoryNotFoundException) {
        respondNotFound()
    } catch (_: DirectoryConflictException) {
        respondError(HttpStatusCode.Conflict, HubErrorCodes.ERR_CONFLICT, MESSAGE_CONFLICT)
    } catch (_: SecurityException) {
        respondForbidden()
    } catch (_: IllegalStateException) {
        respondError(HttpStatusCode.Conflict, HubErrorCodes.ERR_CONFLICT, MESSAGE_CONFLICT)
    } catch (_: IllegalArgumentException) {
        respondError(HttpStatusCode.BadRequest, HubErrorCodes.ERR_BAD_REQUEST, MESSAGE_BAD_REQUEST)
    }
}

private suspend fun ApplicationCall.respondNotFound() =
    respondError(HttpStatusCode.NotFound, HubErrorCodes.ERR_NOT_FOUND, MESSAGE_NOT_FOUND)

private suspend fun ApplicationCall.respondForbidden() =
    respondError(HttpStatusCode.Forbidden, HubErrorCodes.ERR_FORBIDDEN, MESSAGE_FORBIDDEN)

/** Reads and decodes a bounded JSON body; responds 413 / 400 and returns null on failure. */
private suspend inline fun <reified T> ApplicationCall.receiveBody(): T? {
    val text = receiveBoundedText() ?: return null
    val value = HubRestCodec.decodeOrNull<T>(text)
    if (value == null) respondError(HttpStatusCode.BadRequest, HubErrorCodes.ERR_BAD_REQUEST, MESSAGE_BAD_REQUEST)
    return value
}

private fun parseVisibility(value: String): GroupVisibility? = GroupVisibility.entries.firstOrNull { it.name == value }

private fun parseJoinMode(value: String): JoinMode? = JoinMode.entries.firstOrNull { it.name == value }

private fun Department.toDto(directory: OrganizationDirectory) = DepartmentDto(
    id = id,
    name = name,
    adminDeviceIds = adminDeviceIds,
    memberCount = directory.memberCount(id),
    groupCount = directory.groupCount(id),
    hidden = hidden,
)

/** A2: outsiders of a hidden department get zeroed counts (never the real number); hidden flag always ships. */
private fun Department.toPrivacyDto(
    actor: DirectoryActor,
    memberCounts: Map<String, Int>,
    groupCounts: Map<String, Int>,
): DepartmentDto {
    val insider = actor.isOrgAdmin || id == actor.departmentId || hasAdmin(actor.deviceId)
    return DepartmentDto(
        id = id,
        name = name,
        adminDeviceIds = adminDeviceIds,
        memberCount = if (!hidden || insider) memberCounts[id] ?: 0 else 0,
        groupCount = if (!hidden || insider) groupCounts[id] ?: 0 else 0,
        hidden = hidden,
    )
}

/**
 * The published sealing key of a device (ADR-124): PUBLIC material, served only inside the member DTOs of an
 * authenticated, in-scope caller (the routes above decide scope before they ever build a [MemberDto]).
 */
data class PublishedSealingKey(val publicKey: String, val signature: String)

fun interface SealingKeyLookup {
    /** The keys of [deviceIds]; devices without a key are absent. */
    fun lookup(deviceIds: Collection<String>): Map<String, PublishedSealingKey>

    companion object {
        val None: SealingKeyLookup = SealingKeyLookup { emptyMap() }
    }
}

private fun DepartmentMember.toGroupRedactedMemberDto(sealing: SealingKeyLookup): MemberDto {
    val key = sealing.lookup(listOf(deviceId))[deviceId]
    return MemberDto(
        deviceId = deviceId,
        departmentId = "",
        displayName = "",
        role = HubDirectoryValues.ROLE_MEMBER,
        online = false,
        subjectPublicKey = subjectPublicKey,
        sealingPublicKey = key?.publicKey,
        sealingSignature = key?.signature,
    )
}

private fun List<DepartmentMember>.withSealing(
    sealing: SealingKeyLookup,
    isOnline: (String) -> Boolean,
    actor: DirectoryActor,
    directory: OrganizationDirectory,
    contactPolicy: ContactPolicy,
): List<MemberDto> {
    val keys = sealing.lookup(map { it.deviceId })
    return map { member ->
        val visibleProfile = actor.isOrgAdmin ||
            member.deviceId == actor.deviceId ||
            (DirectoryVisibility.canListMember(actor, member, directory) && contactPolicy.mayContact(actor.deviceId, member.deviceId))
        if (!visibleProfile) {
            // Q2b / ERROR-1096: group mates always receive sealing key + identity binding, never hidden department/profile fields.
            MemberDto(
                deviceId = member.deviceId,
                departmentId = "",
                displayName = "",
                role = HubDirectoryValues.ROLE_MEMBER,
                online = false,
                subjectPublicKey = member.subjectPublicKey,
                sealingPublicKey = keys[member.deviceId]?.publicKey,
                sealingSignature = keys[member.deviceId]?.signature,
            )
        } else {
            MemberDto(
                deviceId = member.deviceId,
                departmentId = member.departmentId,
                displayName = member.displayName,
                role = member.role.name,
                online = DirectoryVisibility.presenceVisible(actor, member, directory) && isOnline(member.deviceId),
                subjectPublicKey = member.subjectPublicKey,
                sealingPublicKey = keys[member.deviceId]?.publicKey,
                sealingSignature = keys[member.deviceId]?.signature,
            )
        }
    }
}

/**
 * A2 privacy rendering of a member list: keys are stripped unless
 * [DirectoryVisibility.keysVisible] and [ContactPolicy.mayContact] (or shared hub group),
 * presence is blanked (false, same shape as offline) unless [DirectoryVisibility.presenceVisible].
 */
private fun List<DepartmentMember>.withPrivacy(
    sealing: SealingKeyLookup,
    isOnline: (String) -> Boolean,
    actor: DirectoryActor,
    directory: OrganizationDirectory,
    contactPolicy: ContactPolicy,
): List<MemberDto> {
    // SRV-03: decide who may see keys first, then fetch sealing keys for those members only; a large department no
    // longer pulls key rows that are thrown away for redacted members.
    val visible = map { member ->
        val policyOk = contactPolicy.mayContact(actor.deviceId, member.deviceId) ||
            contactPolicy.shareHubGroup(actor.deviceId, member.deviceId)
        DirectoryVisibility.keysVisible(actor, member, directory) && policyOk
    }
    val keys = sealing.lookup(filterIndexed { i, _ -> visible[i] }.map { it.deviceId })
    return mapIndexed { i, member ->
        val showKeys = visible[i]
        val showPresence = DirectoryVisibility.presenceVisible(actor, member, directory) &&
            contactPolicy.mayContact(actor.deviceId, member.deviceId)
        MemberDto(
            deviceId = member.deviceId,
            departmentId = member.departmentId,
            displayName = member.displayName,
            role = member.role.name,
            online = showPresence && isOnline(member.deviceId),
            subjectPublicKey = if (showKeys) member.subjectPublicKey else null,
            sealingPublicKey = if (showKeys) keys[member.deviceId]?.publicKey else null,
            sealingSignature = if (showKeys) keys[member.deviceId]?.signature else null,
        )
    }
}

private fun GroupCharter.toDto(actor: DirectoryActor, directory: OrganizationDirectory, isOnline: (String) -> Boolean): GroupDto {
    val mayList = directory.canSeeMembers(this, actor)
    val manager = directory.canManage(this, actor)
    return GroupDto(
        id = id,
        name = name,
        departmentId = departmentId,
        visibility = visibility.name,
        joinMode = joinMode.name,
        adminDeviceIds = adminDeviceIds,
        memberDeviceIds = if (mayList) memberDeviceIds else emptyList(),
        memberCount = memberDeviceIds.size,
        onlineCount = memberDeviceIds.count(isOnline),
        pendingCount = if (manager) directory.pendingCount(id) else null,
    )
}

private const val MESSAGE_BAD_REQUEST = "The request could not be processed."
private const val MESSAGE_BAD_ID = "A name, id or value in the request is not valid."
private const val MESSAGE_NEEDS_SCOPE = "Name a department or a group."
private const val MESSAGE_NOT_FOUND = "Not found."
private const val MESSAGE_FORBIDDEN = "Not allowed."
private const val MESSAGE_CONFLICT = "The request conflicts with the current state."

/**
 * JSON string escaping used by the admin pages' hand-built fragments.
 * PHASE-4: the admin UI moves to DTOs and this goes away with it.
 */
internal fun escapeJson(str: String): String {
    return buildString {
        for (ch in str) {
            when (ch) {
                '\\' -> append("\\\\")
                '"' -> append("\\\"")
                '\b' -> append("\\b")
                '\u000C' -> append("\\f")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> {
                    if (ch.code < 0x20) {
                        append(String.format("\\u%04x", ch.code))
                    } else {
                        append(ch)
                    }
                }
            }
        }
    }
}
