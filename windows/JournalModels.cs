namespace NRJournal.Windows;

public sealed class JournalProfile
{
    public string Email { get; set; } = "";
    public string Provider { get; set; } = "OneDrive";
}

public sealed class JournalEntry
{
    public Guid Id { get; set; } = Guid.NewGuid();
    public DateTime OccurredOn { get; set; } = DateTime.Today;
    public DateTime DateEntered { get; set; } = DateTime.Now;
    public string Subject { get; set; } = "";
    public string Journal { get; set; } = "";
    public List<JournalAttachment> Attachments { get; set; } = [];
}

public sealed class JournalAttachment
{
    public string Name { get; set; } = "";
    public string Type { get; set; } = "application/octet-stream";
    public int Size { get; set; }
    public string DataUrl { get; set; } = "";
}
