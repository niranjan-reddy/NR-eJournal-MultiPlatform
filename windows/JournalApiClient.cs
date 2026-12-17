using System.Net;
using System.Net.Http.Headers;
using System.Net.Http.Json;
using System.Security.Cryptography;
using System.Text;
using System.Text.Json;

namespace NRJournal.Windows;

public sealed class JournalApiClient
{
    private static readonly JsonSerializerOptions JsonOptions = new()
    {
        PropertyNamingPolicy = JsonNamingPolicy.CamelCase,
        PropertyNameCaseInsensitive = true
    };
    private static readonly HttpClient Http = new();
    private readonly string _baseUrl = (Environment.GetEnvironmentVariable("NR_JOURNAL_API") ?? "http://localhost:8000").TrimEnd('/');
    private readonly string _tokenPath = Path.Combine(
        Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "NR-eJournal", "session.bin");

    public bool HasSession => File.Exists(_tokenPath);

    public async Task<ApiUser> AuthenticateAsync(string email, string password, bool register)
    {
        using var request = new HttpRequestMessage(HttpMethod.Post, $"{_baseUrl}/auth/{(register ? "register" : "login")}");
        request.Content = JsonContent(new { email, password, platform = "windows" });
        using var response = await Http.SendAsync(request);
        var result = await ReadJsonAsync<AuthenticationResult>(response);
        SaveToken(result.SessionToken);
        return result.User;
    }

    public async Task<ApiUser> GetCurrentUserAsync() => await AuthorizedAsync<ApiUser>(HttpMethod.Get, "/auth/me");

    public async Task<List<JournalEntry>> GetEntriesAsync() =>
        await AuthorizedAsync<List<JournalEntry>>(HttpMethod.Get, "/entries");

    public async Task SaveEntryAsync(JournalEntry entry)
    {
        await AuthorizedAsync<JournalEntry>(
            HttpMethod.Put,
            $"/entries/{Uri.EscapeDataString(entry.Id.ToString())}",
            entry);
    }

    public async Task DeleteEntryAsync(Guid id)
    {
        await AuthorizedAsync<object>(HttpMethod.Delete, $"/entries/{Uri.EscapeDataString(id.ToString())}");
    }

    public async Task<DriveStatus> GetDriveStatusAsync() =>
        await AuthorizedAsync<DriveStatus>(HttpMethod.Get, "/drive/status");

    public async Task<string> StartDriveAuthorizationAsync(string provider)
    {
        var result = await AuthorizedAsync<AuthorizationResponse>(
            HttpMethod.Post,
            $"/oauth/{Uri.EscapeDataString(provider)}/authorize",
            new { platform = "windows" });
        return result.AuthorizationUrl;
    }

    public async Task LogoutAsync()
    {
        try
        {
            await AuthorizedAsync<object>(HttpMethod.Post, "/auth/logout");
        }
        finally
        {
            if (File.Exists(_tokenPath)) File.Delete(_tokenPath);
        }
    }

    public void ClearLocalSession()
    {
        if (File.Exists(_tokenPath)) File.Delete(_tokenPath);
    }

    private async Task<T> AuthorizedAsync<T>(HttpMethod method, string path, object? body = null)
    {
        using var request = new HttpRequestMessage(method, _baseUrl + path);
        request.Headers.Authorization = new AuthenticationHeaderValue("Bearer", LoadToken());
        if (body is not null) request.Content = JsonContent(body);
        using var response = await Http.SendAsync(request);
        return await ReadJsonAsync<T>(response);
    }

    private static StringContent JsonContent(object value) =>
        new(JsonSerializer.Serialize(value, JsonOptions), Encoding.UTF8, "application/json");

    private static async Task<T> ReadJsonAsync<T>(HttpResponseMessage response)
    {
        if (!response.IsSuccessStatusCode)
        {
            var message = await response.Content.ReadAsStringAsync();
            try
            {
                using var document = JsonDocument.Parse(message);
                message = document.RootElement.TryGetProperty("detail", out var detail)
                    ? detail.GetString() ?? response.StatusCode.ToString()
                    : response.StatusCode.ToString();
            }
            catch (JsonException)
            {
                message = response.StatusCode == HttpStatusCode.Unauthorized
                    ? "Session expired. Log in again."
                    : $"Journal API request failed ({(int)response.StatusCode}).";
            }
            throw new HttpRequestException(message, null, response.StatusCode);
        }
        if (response.StatusCode == HttpStatusCode.NoContent)
            return default!;
        var result = await response.Content.ReadFromJsonAsync<T>(JsonOptions);
        return result ?? throw new InvalidDataException("Journal API returned an empty response.");
    }

    private void SaveToken(string token)
    {
        var directory = Path.GetDirectoryName(_tokenPath)!;
        Directory.CreateDirectory(directory);
        var protectedToken = ProtectedData.Protect(Encoding.UTF8.GetBytes(token), null, DataProtectionScope.CurrentUser);
        File.WriteAllBytes(_tokenPath, protectedToken);
    }

    private string LoadToken()
    {
        try
        {
            var protectedToken = File.ReadAllBytes(_tokenPath);
            return Encoding.UTF8.GetString(ProtectedData.Unprotect(protectedToken, null, DataProtectionScope.CurrentUser));
        }
        catch (CryptographicException error)
        {
            throw new InvalidOperationException("The saved session token cannot be unlocked for this Windows account. Log in again.", error);
        }
    }
}

public sealed class AuthenticationResult
{
    public ApiUser User { get; set; } = new();
    public string SessionToken { get; set; } = "";
}

public sealed class ApiUser
{
    public string Id { get; set; } = "";
    public string Email { get; set; } = "";
}

public sealed class DriveStatus
{
    public bool Connected { get; set; }
    public string? Provider { get; set; }
    public string? SyncError { get; set; }
}

public sealed class AuthorizationResponse
{
    public string AuthorizationUrl { get; set; } = "";
}
