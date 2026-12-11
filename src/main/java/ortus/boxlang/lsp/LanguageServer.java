package ortus.boxlang.lsp;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;

import org.eclipse.lsp4j.CodeActionKind;
import org.eclipse.lsp4j.CodeActionOptions;
import org.eclipse.lsp4j.CodeLensOptions;
import org.eclipse.lsp4j.CompletionOptions;
import org.eclipse.lsp4j.ExecuteCommandOptions;
import org.eclipse.lsp4j.InitializeParams;
import org.eclipse.lsp4j.InitializeResult;
import org.eclipse.lsp4j.InitializedParams;
import org.eclipse.lsp4j.MessageParams;
import org.eclipse.lsp4j.MessageType;
import org.eclipse.lsp4j.SemanticTokensWithRegistrationOptions;
import org.eclipse.lsp4j.ServerCapabilities;
import org.eclipse.lsp4j.SetTraceParams;
import org.eclipse.lsp4j.SignatureHelpOptions;
import org.eclipse.lsp4j.TextDocumentSyncKind;
import org.eclipse.lsp4j.jsonrpc.CompletableFutures;
import org.eclipse.lsp4j.jsonrpc.messages.Either;
import org.eclipse.lsp4j.services.LanguageClient;
import org.eclipse.lsp4j.services.LanguageClientAware;
import org.eclipse.lsp4j.services.TextDocumentService;
import org.eclipse.lsp4j.services.WorkspaceService;

import ortus.boxlang.lsp.formatting.FormattingCapabilityCoordinator;
import ortus.boxlang.lsp.lint.LintConfigLoader;
import ortus.boxlang.lsp.workspace.ConfigFileWatcher;
import ortus.boxlang.lsp.workspace.ProjectContextProvider;
import ortus.boxlang.lsp.workspace.SemanticTokensContract;

public class LanguageServer implements org.eclipse.lsp4j.services.LanguageServer, LanguageClientAware {

	private final BoxLangWorkspaceService			workspaceService;
	private final BoxLangTextDocumentService		textDocumentService;
	private final ProjectContextProvider			projectContextProvider;
	private final FormattingCapabilityCoordinator	formattingCapabilityCoordinator;

	private final ConfigFileWatcher					configFileWatcher;
	private LanguageClient							client;
	private boolean									supportsFileWatch;
	private volatile boolean						shuttingDown;

	public LanguageServer() {
		this( createDefaults() );
	}

	private LanguageServer( DefaultServices defaults ) {
		this( defaults.workspaceService(), new BoxLangTextDocumentService(), ProjectContextProvider.getInstance(), defaults.formattingCapabilityCoordinator() );
	}

	private static DefaultServices createDefaults() {
		FormattingCapabilityCoordinator formattingCapabilityCoordinator = new FormattingCapabilityCoordinator();
		return new DefaultServices( new BoxLangWorkspaceService( formattingCapabilityCoordinator ), formattingCapabilityCoordinator );
	}

	LanguageServer(
	    BoxLangWorkspaceService workspaceService,
	    BoxLangTextDocumentService textDocumentService,
	    ProjectContextProvider projectContextProvider,
	    FormattingCapabilityCoordinator formattingCapabilityCoordinator ) {
		this.workspaceService					= workspaceService;
		this.textDocumentService				= textDocumentService;
		this.projectContextProvider				= projectContextProvider;
		this.formattingCapabilityCoordinator	= formattingCapabilityCoordinator;
		this.projectContextProvider.setFormattingCapabilityCoordinator( formattingCapabilityCoordinator );
		this.configFileWatcher = new ConfigFileWatcher( projectContextProvider::handleConfigFileChange );
	}

	private record DefaultServices( BoxLangWorkspaceService workspaceService, FormattingCapabilityCoordinator formattingCapabilityCoordinator ) {
	}

	@Override
	public CompletableFuture<InitializeResult> initialize( InitializeParams params ) {
		return CompletableFutures.computeAsync( ( cancelToken ) -> {
			ServerCapabilities	capabilities							= new ServerCapabilities();
			boolean				supportsDynamicFormattingRegistration	= params.getCapabilities() != null
			    && params.getCapabilities().getTextDocument() != null
			    && params.getCapabilities().getTextDocument().getFormatting() != null
			    && params.getCapabilities().getTextDocument().getFormatting().getDynamicRegistration() == true;
			formattingCapabilityCoordinator.setSupportsDynamicRegistration( supportsDynamicFormattingRegistration );
			App.logger.info( "Formatting initialization: dynamicRegistrationSupported={} staticAdvertisement={} workspaceFolders={}",
			    supportsDynamicFormattingRegistration,
			    formattingCapabilityCoordinator.shouldAdvertiseFormattingStatically(),
			    params.getWorkspaceFolders() == null ? 0 : params.getWorkspaceFolders().size() );

			capabilities.setTextDocumentSync( TextDocumentSyncKind.Incremental );
			capabilities.setDocumentSymbolProvider( true );
			capabilities.setDefinitionProvider( true );
			capabilities.setTypeDefinitionProvider( true );
			capabilities.setImplementationProvider( true );
			capabilities.setHoverProvider( true );
			capabilities.setDocumentFormattingProvider( formattingCapabilityCoordinator.shouldAdvertiseFormattingStatically() );
			CompletionOptions completionOptions = new CompletionOptions();
			capabilities.setReferencesProvider( true );
			capabilities.setDocumentHighlightProvider( true );

			completionOptions.setTriggerCharacters( List.of( ".", "<", ":", " " ) );
			capabilities.setCompletionProvider( completionOptions );

			SignatureHelpOptions signatureHelpOptions = new SignatureHelpOptions();
			signatureHelpOptions.setTriggerCharacters( List.of( "(", "," ) );
			capabilities.setSignatureHelpProvider( signatureHelpOptions );
			// NOTE: Do NOT register setDiagnosticProvider here. Advertising the pull model
			// causes VS Code to issue textDocument/diagnostic requests AND continue receiving
			// publishDiagnostics push notifications, rendering both sets and producing
			// duplicate squiggles. We use push-only diagnostics via client.publishDiagnostics().
			capabilities.setCodeLensProvider( new CodeLensOptions( true ) );
			capabilities.setCodeActionProvider( new CodeActionOptions( List.of(
			    CodeActionKind.QuickFix,
			    CodeActionKind.SourceFixAll,
			    CodeActionKind.RefactorRewrite
			) ) );
			List<String> executeCommands = new ArrayList<>( List.of(
			    BoxLangWorkspaceService.CREATE_BXLINT_CONFIG_COMMAND,
			    BoxLangWorkspaceService.SHOW_DOCUMENT_COMMAND
			) );
			if ( formattingCapabilityCoordinator.isRuntimeSupported() ) {
				executeCommands.add( BoxLangWorkspaceService.CREATE_FORMATTER_CONFIG_COMMAND );
				executeCommands.add( BoxLangWorkspaceService.CONVERT_CFFORMAT_CONFIG_COMMAND );
			}
			capabilities.setExecuteCommandProvider( new ExecuteCommandOptions( executeCommands ) );
			capabilities.setWorkspaceSymbolProvider( true );
			SemanticTokensWithRegistrationOptions semanticTokensOptions = new SemanticTokensWithRegistrationOptions();
			semanticTokensOptions.setLegend( SemanticTokensContract.LEGEND );
			semanticTokensOptions.setFull( Either.forLeft( true ) );
			capabilities.setSemanticTokensProvider( semanticTokensOptions );

			// TODO add an initialize method to ProjectContextProvider to pass in workspace folders
			// and other client capabilities as needed
			// as well as enforce the proper order of operations
			projectContextProvider.setWorkspaceFolders( params.getWorkspaceFolders() );

			supportsFileWatch = params.getCapabilities() != null
			    && params.getCapabilities().getWorkspace() != null
			    && params.getCapabilities().getWorkspace().getDidChangeWatchedFiles() != null
			    && Boolean.TRUE.equals( params.getCapabilities().getWorkspace().getDidChangeWatchedFiles().getDynamicRegistration() );

			capabilities.setDocumentFormattingProvider( formattingCapabilityCoordinator.shouldAdvertiseFormattingStatically() );

			return new InitializeResult( capabilities );
		} );
	}

	@Override
	public void initialized( InitializedParams params ) {
		App.logger.info( "Received initialized notification" );
		LintConfigLoader.get();
		workspaceService.loadInitialConfiguration().thenRun( () -> {
			if ( shuttingDown ) {
				return;
			}
			App.logger.info( "Continuing startup after initial workspace configuration load" );
			formattingCapabilityCoordinator.refresh( LintConfigLoader.get(), projectContextProvider.getUserSettings() );

			configFileWatcher.start( projectContextProvider.getWorkspaceFolders(), client, supportsFileWatch );

			projectContextProvider.recomputeAndPublishDiagnosticsForOpenDocuments();
			projectContextProvider.parseWorkspace();
		} );
	}

	@Override
	public CompletableFuture<Object> shutdown() {
		shuttingDown = true;
		configFileWatcher.close();
		App.logger.info( "Language server config watching stopped" );
		return CompletableFuture.completedFuture( null );
	}

	@Override
	public void exit() {
		shutdown();
		App.logger.info( "Received exit command - exiting" );
		System.exit( 0 );
	}

	@Override
	public void setTrace( SetTraceParams params ) {
		App.logger.info( "Received setTrace command" );
	}

	@Override
	public TextDocumentService getTextDocumentService() {
		return textDocumentService;
	}

	@Override
	public WorkspaceService getWorkspaceService() {
		return workspaceService;
	}

	@Override
	public void connect( LanguageClient client ) {
		this.client = client;
		workspaceService.setLanguageClient( client );
		projectContextProvider.setLanguageClient( client );
		formattingCapabilityCoordinator.setLanguageClient( client );
		App.logger.info( "Refreshing formatting capability state after client connection" );
		formattingCapabilityCoordinator.refresh( LintConfigLoader.get(), projectContextProvider.getUserSettings() );

		client.showMessage( new MessageParams( MessageType.Info, "Connected to the BoxLang Language Server!" ) );
	}

}
