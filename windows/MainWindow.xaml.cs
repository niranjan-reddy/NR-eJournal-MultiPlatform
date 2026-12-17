using Microsoft.Win32;
using System.Diagnostics;
using System.IO;
using System.Net;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Media;

namespace NRJournal.Windows;

public partial class MainWindow : Window
{
    private readonly JournalApiClient _api = new();
    private List<JournalEntry> _entries = [];
    private ApiUser? _profile;
    private string _selectedProvider = "onedrive";
    private bool _registerMode;
    private bool _settingCalendar;

    public MainWindow()
    {
        InitializeComponent();
        MonthInput.ItemsSource = Enumerable.Range(1, 12).Select(month => new DateTime(2000, month, 1).ToString("MMMM")).ToList();
        YearInput.ItemsSource = Enumerable.Range(DateTime.Today.Year - 15, 31).ToList();
        SetCalendar(DateTime.Today);
        _registerMode = !_api.HasSession;
        Loaded += async (_, _) => await InitializeAsync();
    }

    private async Task InitializeAsync()
    {
        if (!_api.HasSession)
        {
            ShowAuth();
            return;
        }
        try
        {
            _profile = await _api.GetCurrentUserAsync();
            await ShowJournalAsync();
        }
        catch (HttpRequestException exception) when (exception.StatusCode == HttpStatusCode.Unauthorized)
        {
            _api.ClearLocalSession();
            _registerMode = false;
            ShowAuth();
            ErrorText.Text = "Your saved session expired. Log in again.";
        }
        catch (Exception exception)
        {
            ShowAuth();
            ErrorText.Text = $"The journal service is unavailable. Your saved session has been kept. ({exception.Message})";
        }
    }

    private void ShowAuth()
    {
        AuthPanel.Visibility = Visibility.Visible;
        JournalPanel.Visibility = Visibility.Collapsed;
        LogoutButton.Visibility = Visibility.Collapsed;
        AuthTitle.Text = _registerMode ? "Start your journal" : "Welcome back";
        AuthHint.Text = _registerMode ? "Create an account and connect your cloud drive." : "Log in to continue to your journal.";
        AuthButton.Content = _registerMode ? "Create account & connect drive" : "Log in";
        SwitchAuthButton.Content = _registerMode ? "I already have an account" : "Create account instead";
        ProviderPanel.Visibility = _registerMode ? Visibility.Visible : Visibility.Collapsed;
        ErrorText.Text = "";
    }

    private async Task ShowJournalAsync()
    {
        _entries = await _api.GetEntriesAsync();
        var drive = await _api.GetDriveStatusAsync();
        AuthPanel.Visibility = Visibility.Collapsed;
        JournalPanel.Visibility = Visibility.Visible;
        LogoutButton.Visibility = Visibility.Visible;
        UserNameText.Text = _profile?.Email ?? "";
        if (drive.Connected && drive.Provider is not null)
        {
            _selectedProvider = drive.Provider;
            DriveProviderInput.SelectedIndex = drive.Provider switch
            {
                "google-drive" => 1,
                "dropbox" => 2,
                _ => 0
            };
        }
        DriveButton.Content = drive.Connected ? $"Drive: {drive.Provider} · refresh" : "Connect drive";
        RefreshEntries();
        JournalCalendar.SelectedDate ??= DateTime.Today;
    }

    private async void Authenticate_Click(object sender, RoutedEventArgs e)
    {
        try
        {
            _profile = await _api.AuthenticateAsync(EmailInput.Text.Trim(), PasswordInput.Password, _registerMode);
            PasswordInput.Clear();
            await ShowJournalAsync();
            if (_registerMode)
                await ConnectDriveAsync();
        }
        catch (Exception exception)
        {
            ErrorText.Text = ApiError(exception);
        }
    }

    private void SwitchAuth_Click(object sender, RoutedEventArgs e)
    {
        _registerMode = !_registerMode;
        ShowAuth();
    }

    private async void Logout_Click(object sender, RoutedEventArgs e)
    {
        string? error = null;
        try
        {
            await _api.LogoutAsync();
        }
        catch (Exception exception)
        {
            error = $"Unable to revoke the session on the server: {exception.Message}";
        }
        _registerMode = false;
        ShowAuth();
        if (error is not null) ErrorText.Text = error;
    }

    private async void ConnectDrive_Click(object sender, RoutedEventArgs e) => await ConnectDriveAsync();

    private async Task ConnectDriveAsync()
    {
        try
        {
            var status = await _api.GetDriveStatusAsync();
            if (status.Connected)
            {
                await ShowJournalAsync();
                return;
            }
            var selector = _registerMode ? ProviderInput : DriveProviderInput;
            if (selector.SelectedItem is ComboBoxItem selected)
            {
                _selectedProvider = selected.Content.ToString() switch
                {
                    "Google Drive" => "google-drive",
                    "Dropbox" => "dropbox",
                    _ => "onedrive"
                };
            }
            var authorizationUrl = await _api.StartDriveAuthorizationAsync(_selectedProvider);
            Process.Start(new ProcessStartInfo(authorizationUrl) { UseShellExecute = true });
            MessageBox.Show(this, "Complete authorization in your browser, then return here and press Connect drive to refresh the status.", "Authorize cloud drive", MessageBoxButton.OK, MessageBoxImage.Information);
        }
        catch (Exception exception)
        {
            MessageBox.Show(this, ApiError(exception), "Drive authorization unavailable", MessageBoxButton.OK, MessageBoxImage.Warning);
        }
    }

    private void SetCalendar(DateTime date)
    {
        _settingCalendar = true;
        MonthInput.SelectedIndex = date.Month - 1;
        YearInput.SelectedItem = date.Year;
        JournalCalendar.DisplayDate = date;
        _settingCalendar = false;
    }

    private void Calendar_SelectionChanged(object sender, SelectionChangedEventArgs e)
    {
        if (_settingCalendar || MonthInput.SelectedIndex < 0 || YearInput.SelectedItem is not int year)
            return;
        var month = MonthInput.SelectedIndex + 1;
        JournalCalendar.DisplayDate = new DateTime(year, month, 1);
        RefreshEntries();
    }

    private void PreviousMonth_Click(object sender, RoutedEventArgs e) =>
        SetCalendar(JournalCalendar.DisplayDate.AddMonths(-1));

    private void NextMonth_Click(object sender, RoutedEventArgs e) =>
        SetCalendar(JournalCalendar.DisplayDate.AddMonths(1));

    private void Calendar_SelectedDatesChanged(object? sender, SelectionChangedEventArgs e) => RefreshEntries();

    private void RefreshEntries()
    {
        if (JournalCalendar.SelectedDate is not DateTime selected)
            return;
        SelectedDayText.Text = selected.ToString("MMMM d, yyyy");
        EntriesList.ItemsSource = _entries.Where(entry => entry.OccurredOn.Date == selected.Date)
            .OrderByDescending(entry => entry.DateEntered).ToList();
        EntriesList.DisplayMemberPath = nameof(JournalEntry.Subject);
    }

    private async void EntriesList_SelectionChanged(object sender, SelectionChangedEventArgs e)
    {
        if (EntriesList.SelectedItem is JournalEntry entry)
            await EditEntryAsync(entry);
    }

    private async void NewEntry_Click(object sender, RoutedEventArgs e) => await EditEntryAsync(new JournalEntry
    {
        OccurredOn = JournalCalendar.SelectedDate ?? DateTime.Today,
        DateEntered = DateTime.Now
    }, isNew: true);

    private async Task EditEntryAsync(JournalEntry entry, bool isNew = false)
    {
        var dialog = new EntryWindow(entry, isNew) { Owner = this };
        if (dialog.ShowDialog() != true)
            return;
        try
        {
            await _api.SaveEntryAsync(dialog.Entry);
            var index = _entries.FindIndex(item => item.Id == dialog.Entry.Id);
            if (index >= 0) _entries[index] = dialog.Entry;
            else _entries.Add(dialog.Entry);
            await ShowJournalAsync();
        }
        catch (Exception exception)
        {
            MessageBox.Show(this, $"Unable to save the entry: {ApiError(exception)}", "Save failed", MessageBoxButton.OK, MessageBoxImage.Error);
        }
    }

    private static string ApiError(Exception exception) =>
        exception is HttpRequestException { StatusCode: HttpStatusCode.Unauthorized }
            ? "Your session expired. Log in again."
            : exception.Message;
}

public sealed class EntryWindow : Window
{
    private readonly JournalEntry _entry;
    private readonly bool _isNew;
    private readonly DatePicker _occurredOn = new() { Margin = new Thickness(0, 5, 0, 12) };
    private readonly TextBox _subject = new() { Margin = new Thickness(0, 5, 0, 12), Padding = new Thickness(8) };
    private readonly TextBox _journal = new() { AcceptsReturn = true, TextWrapping = TextWrapping.Wrap, VerticalScrollBarVisibility = ScrollBarVisibility.Auto, MinHeight = 220, Padding = new Thickness(8) };
    private readonly TextBlock _attachmentsText = new() { Text = "No attachments selected", Margin = new Thickness(0, 8, 0, 8), TextWrapping = TextWrapping.Wrap };
    private readonly List<JournalAttachment> _attachments;

    public JournalEntry Entry { get; private set; }

    public EntryWindow(JournalEntry entry, bool isNew)
    {
        _entry = entry;
        Entry = entry;
        _isNew = isNew;
        _attachments = [.. entry.Attachments];
        Title = isNew ? "New journal entry" : "Edit journal entry";
        Width = 650;
        Height = 720;
        MinHeight = 600;
        WindowStartupLocation = WindowStartupLocation.CenterOwner;
        Background = new SolidColorBrush(Color.FromRgb(246, 247, 245));
        Content = BuildContent();
        _occurredOn.SelectedDate = entry.OccurredOn;
        _subject.Text = entry.Subject;
        _journal.Text = entry.Journal;
        UpdateAttachmentLabel();
    }

    private UIElement BuildContent()
    {
        var panel = new StackPanel { Margin = new Thickness(30) };
        panel.Children.Add(new TextBlock { Text = _isNew ? "A NEW PAGE" : "EDIT ENTRY", Foreground = new SolidColorBrush(Color.FromRgb(85, 121, 99)), FontWeight = FontWeights.Bold });
        panel.Children.Add(new TextBlock { Text = _isNew ? "What’s on your mind?" : "Your journal entry", FontSize = 25, Margin = new Thickness(0, 7, 0, 15) });
        AddField(panel, "When Occurred", _occurredOn);
        AddField(panel, "Subject", _subject);
        AddField(panel, "Journal", _journal);
        var attachmentButton = new Button { Content = "Add attachments…" };
        attachmentButton.Click += AddAttachments_Click;
        panel.Children.Add(attachmentButton);
        panel.Children.Add(_attachmentsText);
        var actions = new StackPanel { Orientation = Orientation.Horizontal, HorizontalAlignment = HorizontalAlignment.Right, Margin = new Thickness(0, 18, 0, 0) };
        var discard = new Button { Content = "Discard" };
        discard.Click += (_, _) =>
        {
            if (MessageBox.Show(this, "Discard this entry?", "Confirm discard", MessageBoxButton.YesNo, MessageBoxImage.Warning) == MessageBoxResult.Yes)
                DialogResult = false;
        };
        var save = new Button { Content = "Save", Background = new SolidColorBrush(Color.FromRgb(85, 121, 99)), Foreground = Brushes.White };
        save.Click += Save_Click;
        actions.Children.Add(discard);
        actions.Children.Add(save);
        panel.Children.Add(actions);
        return new ScrollViewer { Content = panel, VerticalScrollBarVisibility = ScrollBarVisibility.Auto };
    }

    private static void AddField(Panel panel, string label, UIElement field)
    {
        panel.Children.Add(new TextBlock { Text = label, FontWeight = FontWeights.SemiBold, Margin = new Thickness(0, 7, 0, 0) });
        panel.Children.Add(field);
    }

    private void AddAttachments_Click(object sender, RoutedEventArgs e)
    {
        var picker = new OpenFileDialog
        {
            Multiselect = true,
            Filter = "Images and documents|*.png;*.jpg;*.jpeg;*.gif;*.bmp;*.pdf;*.txt;*.doc;*.docx;*.xls;*.xlsx|All files|*.*"
        };
        if (picker.ShowDialog(this) != true)
            return;
        foreach (var path in picker.FileNames)
        {
            var file = new FileInfo(path);
            if (file.Length > 5 * 1024 * 1024)
            {
                MessageBox.Show(this, $"{file.Name} exceeds the 5 MB per-file limit.", "Attachment too large", MessageBoxButton.OK, MessageBoxImage.Warning);
                continue;
            }
            _attachments.Add(new JournalAttachment
            {
                Name = file.Name,
                Type = MimeType(file.Extension),
                Size = checked((int)file.Length),
                DataUrl = $"data:{MimeType(file.Extension)};base64,{Convert.ToBase64String(File.ReadAllBytes(path))}"
            });
        }
        UpdateAttachmentLabel();
    }

    private void UpdateAttachmentLabel() =>
        _attachmentsText.Text = _attachments.Count == 0 ? "No attachments selected" : string.Join(", ", _attachments.Select(file => file.Name));

    private static string MimeType(string extension) => extension.ToLowerInvariant() switch
    {
        ".png" => "image/png",
        ".jpg" or ".jpeg" => "image/jpeg",
        ".gif" => "image/gif",
        ".bmp" => "image/bmp",
        ".pdf" => "application/pdf",
        ".txt" => "text/plain",
        ".doc" => "application/msword",
        ".docx" => "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
        ".xls" => "application/vnd.ms-excel",
        ".xlsx" => "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
        _ => "application/octet-stream"
    };

    private void Save_Click(object sender, RoutedEventArgs e)
    {
        if (_occurredOn.SelectedDate is not DateTime occurredOn || string.IsNullOrWhiteSpace(_journal.Text))
        {
            MessageBox.Show(this, "Choose when it occurred and enter journal text.", "Required fields", MessageBoxButton.OK, MessageBoxImage.Information);
            return;
        }
        Entry = new JournalEntry
        {
            Id = _entry.Id,
            OccurredOn = occurredOn.Date,
            DateEntered = _entry.DateEntered,
            Subject = _subject.Text.Trim(),
            Journal = _journal.Text,
            Attachments = _attachments
        };
        DialogResult = true;
    }
}
