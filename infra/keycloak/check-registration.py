"""Checks the self-registration of the local realm (issues #160, #210). Dev only; needs nothing but Python 3.

Registers a new user through the login page, as a browser would, while also posting the admin-only attributes, and
checks that the user can sign in to warehouse-spa without any platform role or attribute. Also checks that a user created
through the Admin API, like a staff member, keeps a username that differs from the e-mail address.

    python infra/keycloak/check-registration.py      # reads the admin login from infra/.env
"""
import base64
import hashlib
import html
import http.cookiejar
import json
import pathlib
import re
import secrets
import sys
import urllib.error
import urllib.parse
import urllib.request

ENV = dict(line.split("=", 1) for line in (pathlib.Path(__file__).parent.parent / ".env").read_text().splitlines()
           if "=" in line and not line.startswith("#"))
KEYCLOAK = "http://localhost:" + ENV.get("KEYCLOAK_HOST_PORT", "8180")
REALM = KEYCLOAK + "/realms/warehouse"
REDIRECT = "http://localhost:5173/"
PLATFORM_ROLES = {"SELLER", "ADMIN", "WAREHOUSE_MANAGER", "WAREHOUSE_WORKER", "SERVICE"}
ADMIN_ONLY = {"seller_id", "warehouse_ids", "staff_record_id"}


class StopAtTheSpa(urllib.request.HTTPRedirectHandler):
    """The SPA does not run here, so the redirect back to it is not followed."""

    def redirect_request(self, req, fp, code, msg, headers, newurl):
        return None if newurl.startswith(REDIRECT) else super().redirect_request(req, fp, code, msg, headers, newurl)


# Keycloak marks its cookies as secure; browsers accept that on http://localhost, Python only if told so
cookies = http.cookiejar.CookieJar(http.cookiejar.DefaultCookiePolicy(secure_protocols=("http", "https")))
browser = urllib.request.build_opener(StopAtTheSpa, urllib.request.HTTPCookieProcessor(cookies))


def fetch(url, form=None, token=None, method=None):
    request = urllib.request.Request(url, urllib.parse.urlencode(form).encode() if form else None, method=method)
    if token:
        request.add_header("Authorization", "Bearer " + token)
    return browser.open(request, timeout=30).read().decode()


def token(realm_url, **form):
    return json.loads(fetch(realm_url + "/protocol/openid-connect/token", form))["access_token"]


def check(text, ok):
    print(("ok      " if ok else "FAILED  ") + text)
    if not ok:
        sys.exit(1)


username = f"applicant-{secrets.token_hex(4)}"
email = f"{username}@example.test"
password = secrets.token_urlsafe(12)
verifier = secrets.token_urlsafe(48)
challenge = base64.urlsafe_b64encode(hashlib.sha256(verifier.encode()).digest()).decode().rstrip("=")
login_page = fetch(REALM + "/protocol/openid-connect/auth?" + urllib.parse.urlencode({
    "client_id": "warehouse-spa", "response_type": "code", "scope": "openid", "redirect_uri": REDIRECT,
    "code_challenge": challenge, "code_challenge_method": "S256"}))
link = re.search(r'href="([^"]*/login-actions/registration[^"]*)"', login_page)
check("the login page has a Register link", link is not None)

page = fetch(urllib.parse.urljoin(KEYCLOAK, html.unescape(link.group(1))))
action = html.unescape(re.search(r'<form[^>]*action="([^"]+)"', page).group(1))
check("the form asks for a username", re.search(r'name="username"', page) is not None)
check("the form asks for no admin-only attribute",
      not re.search(r'name="[^"]*(seller_id|warehouse_ids|staff_record_id)"', page))
form = {"username": username, "email": email, "firstName": "Test", "lastName": "Applicant", "password": password,
        "password-confirm": password}
for name in ADMIN_ONLY:
    form[name] = form["user.attributes." + name] = "00000000-0000-7000-8000-000000000001"
try:
    fetch(action, form)
    location = ""
except urllib.error.HTTPError as redirect:
    location = redirect.headers.get("Location", "")
code = urllib.parse.parse_qs(urllib.parse.urlparse(location).query).get("code")
check("the registered user is signed in to warehouse-spa", bool(code))

access = token(REALM, grant_type="authorization_code", client_id="warehouse-spa", code=code[0], redirect_uri=REDIRECT,
               code_verifier=verifier)
payload = access.split(".")[1]
claims = json.loads(base64.urlsafe_b64decode(payload + "=" * (-len(payload) % 4)))
check(f"the token has only default roles: {sorted(claims.get('roles', []))}",
      claims.get("roles") and not PLATFORM_ROLES & set(claims["roles"]))
check("the token has no admin-only claim", not ADMIN_ONLY & set(claims))

admin = token(KEYCLOAK + "/realms/master", grant_type="password", client_id="admin-cli",
              username=ENV.get("KEYCLOAK_ADMIN", "admin"), password=ENV["KEYCLOAK_ADMIN_PASSWORD"])
user_url = f"{KEYCLOAK}/admin/realms/warehouse/users/{claims['sub']}"
user = json.loads(fetch(user_url, token=admin))
try:
    by_email = token(REALM, grant_type="password", client_id="dev-cli", username=email, password=password)
except urllib.error.HTTPError:
    by_email = None
fetch(user_url, token=admin, method="DELETE")  # only the user this run has registered
check("no admin-only attribute was stored", not ADMIN_ONLY & set(user.get("attributes", {})))
check("the chosen username was stored", (user["username"], user["email"]) == (username, email))
check("sign-in with the e-mail address works too", bool(by_email))

staff = {"username": f"staff-{secrets.token_hex(4)}", "email": f"{secrets.token_hex(4)}@example.test"}
users_url = KEYCLOAK + "/admin/realms/warehouse/users"
request = urllib.request.Request(users_url, json.dumps(staff).encode(), {
    "Content-Type": "application/json", "Authorization": "Bearer " + admin})
created_url = browser.open(request, timeout=30).headers["Location"]
created = json.loads(fetch(created_url, token=admin))
fetch(created_url, token=admin, method="DELETE")  # only the user this run has created
check("a user created through the Admin API keeps the given username", created["username"] == staff["username"])
