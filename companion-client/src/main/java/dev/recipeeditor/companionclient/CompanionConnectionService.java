package dev.recipeeditor.companionclient;

import dev.recipeeditor.companionprotocol.*;
import dev.recipeeditor.companionprotocol.ProtocolException;
import dev.recipeeditor.companionprotocol.RuntimeData.*;
import com.google.gson.JsonObject;
import java.nio.file.Path;
import java.net.*;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Consumer;

/** All socket I/O runs on one worker. Cancellation closes the socket to release blocked reads. */
public final class CompanionConnectionService implements AutoCloseable,ItemPreviewClient {
    private static final List<CompanionRuntimeProfile> DEFAULT_PROFILES =
            List.of(new CompanionRuntimeProfile("1.20.1", "FORGE", "47."));
    private static final class PreviewUnavailable extends IOException {private PreviewUnavailable(final String message){super(message);}}
    private final ExecutorService worker=Executors.newSingleThreadExecutor(Thread.ofVirtual().name("companion-client",0).factory());
    private final List<Consumer<CompanionConnectionStatus>> listeners=new CopyOnWriteArrayList<>();
    private final ScheduledExecutorService heartbeat=Executors.newSingleThreadScheduledExecutor(Thread.ofVirtual().name("companion-heartbeat",0).factory());
    private final java.util.concurrent.atomic.AtomicBoolean heartbeatPending=new java.util.concurrent.atomic.AtomicBoolean();
    private final ProtocolCodec codec=new ProtocolCodec();
    private volatile Socket socket;
    private volatile CompanionConnectionStatus status=CompanionConnectionStatus.DISCONNECTED;
    private volatile boolean cancelled;
    private volatile SessionCredentials credentials;
    private volatile Path previewInstance;
    private String companionVersion="";
    private boolean materialsSupported;
    private volatile boolean gregTechRefreshSupported;
    private volatile boolean previewsSupported;
    private volatile String previewContext="";
    private volatile String rendererState="UNKNOWN", lastPreviewError="";
    private volatile String clientLanguage="";
    private volatile Set<String> capabilityIds=Set.of();
    private volatile Map<String,String> connectionEnvironment=Map.of();
    private volatile int connectionProtocol;
    private volatile boolean snapshotReady;
    private final java.util.concurrent.atomic.AtomicLong previewRequested=new java.util.concurrent.atomic.AtomicLong(),previewSent=new java.util.concurrent.atomic.AtomicLong(),previewTransferred=new java.util.concurrent.atomic.AtomicLong(),previewFailed=new java.util.concurrent.atomic.AtomicLong();
    public String previewStatistics(){return "requested="+previewRequested.get()+", sent="+previewSent.get()+", PNG transferred="+previewTransferred.get()+", failed="+previewFailed.get();}
    private final Semaphore previewSlots=new Semaphore(8);
    private final Set<CompletableFuture<List<ItemPreviewResponse>>> previewFutures=ConcurrentHashMap.newKeySet();
    private final long syncKeepaliveNanos;
    private final List<CompanionRuntimeProfile> runtimeProfiles;
    private final Set<String> pendingKeepalives=new HashSet<>();
    public CompanionConnectionService(){this(java.time.Duration.ofSeconds(30));}
    public CompanionConnectionService(final List<CompanionRuntimeProfile> runtimeProfiles) {
        this(java.time.Duration.ofSeconds(30), runtimeProfiles);
    }
    CompanionConnectionService(final java.time.Duration keepaliveInterval) {
        this(keepaliveInterval, DEFAULT_PROFILES);
    }
    private CompanionConnectionService(final java.time.Duration keepaliveInterval, final List<CompanionRuntimeProfile> runtimeProfiles){this.runtimeProfiles=List.copyOf(runtimeProfiles);syncKeepaliveNanos=keepaliveInterval.toNanos();if(syncKeepaliveNanos<=0)throw new IllegalArgumentException("Positive keepalive interval required");heartbeat.scheduleWithFixedDelay(()->{if(status==CompanionConnectionStatus.CONNECTED&&heartbeatPending.compareAndSet(false,true))try{worker.submit(()->{try{if(status==CompanionConnectionStatus.CONNECTED)request(MessageType.PING,new JsonObject(),MessageType.PONG);}catch(Exception lost){closeSocket();state(cancelled?CompanionConnectionStatus.DISCONNECTED:CompanionConnectionStatus.ERROR);}finally{heartbeatPending.set(false);}});}catch(RejectedExecutionException ended){heartbeatPending.set(false);}},5,5,TimeUnit.SECONDS);}
    public CompanionConnectionStatus status(){return status;}
    public String companionVersion(){return companionVersion;}
    public void addListener(final Consumer<CompanionConnectionStatus> listener){listeners.add(listener);}
    public void removeListener(final Consumer<CompanionConnectionStatus> listener){listeners.remove(listener);}
    private final org.slf4j.Logger logger=org.slf4j.LoggerFactory.getLogger(CompanionConnectionService.class);
    private void state(final CompanionConnectionStatus value){
        final var previous=status;
        status=value;
        if(previous!=value)logger.info("Desktop Companion connection {} → {}",previous,value);
        listeners.forEach(listener->listener.accept(value));
    }
    public CompletableFuture<Void> connect(final Path sessionFile){return connect(sessionFile,null);}
    private final java.util.concurrent.atomic.AtomicLong connectionRevision=new java.util.concurrent.atomic.AtomicLong();
    public CompletableFuture<Void> connect(final Path sessionFile,final Path expectedInstance){
        final long revision=connectionRevision.incrementAndGet();
        return CompletableFuture.runAsync(()->{
        try{
            final var file=sessionFile.toRealPath();
            final var instance=file.endsWith(Path.of("config","mre_companion","session.json"))?file.getParent().getParent().getParent():null;
            if(expectedInstance!=null&&!expectedInstance.toRealPath().equals(instance))
                throw new IOException("Companion session file does not belong to the selected Minecraft instance");
            open(SessionCredentials.load(file),instance,revision);
        }catch(Exception failure){failConnection(revision,failure);}
    },worker);}
    public CompletableFuture<Void> connect(final SessionCredentials session){
        final long revision=connectionRevision.incrementAndGet();
        return CompletableFuture.runAsync(()->{try{open(session,null,revision);}catch(Exception failure){failConnection(revision,failure);}},worker);
    }
    private synchronized void failConnection(final long revision,final Exception failure){
        verifyConnectionRevision(revision);previewInstance=null;cancelled=false;fail(failure);
    }
    private void verifyConnectionRevision(final long revision){
        if(connectionRevision.get()!=revision)throw new CancellationException("Companion connection superseded");
    }
    private synchronized Socket beginConnection(final SessionCredentials session,final Path instance,final long revision){
        verifyConnectionRevision(revision);
        closeSocket();pendingKeepalives.clear();cancelled=false;credentials=Objects.requireNonNull(session);previewInstance=instance;
        final var connected=new Socket();socket=connected;state(CompanionConnectionStatus.CONNECTING);return connected;
    }
    private void open(final SessionCredentials session,final Path instance,final long revision)throws IOException {
        final var connected=beginConnection(session,instance,revision);
        connected.connect(new InetSocketAddress(InetAddress.getByName("127.0.0.1"),session.port()),3000);connected.setSoTimeout(5000);
        final String nonce=SessionCredentials.nonce();final var hello=new JsonObject();hello.addProperty("clientNonce",nonce);final var challenge=request(MessageType.HANDSHAKE,hello,MessageType.HANDSHAKE_RESPONSE);
        final String server=ProtocolCodec.required(challenge,"serverNonce");
        if(!session.sessionId().equals(ProtocolCodec.required(challenge,"sessionId"))||!session.matches(session.proof("server",nonce,server),ProtocolCodec.required(challenge,"proof")))throw new ProtocolException("Companion server authentication failed");
        final var auth=new JsonObject();auth.addProperty("proof",session.proof("client",nonce,server));final var response=request(MessageType.HANDSHAKE,auth,MessageType.HANDSHAKE_RESPONSE);
        if(!response.has("authenticated")||!response.get("authenticated").getAsBoolean())throw new ProtocolException("Authentication rejected");
        connected.setSoTimeout(15000);completeHandshake(session,revision,response);
    }
    private synchronized void completeHandshake(final SessionCredentials session,final long revision,final JsonObject response)throws ProtocolException {
        verifyConnectionRevision(revision);
        capabilityIds=Set.of();connectionEnvironment=Map.of();connectionProtocol=session.protocolVersion();
        previewsSupported=false;materialsSupported=false;gregTechRefreshSupported=false;
        rendererState="UNKNOWN";snapshotReady=false;lastPreviewError="";previewContext="";clientLanguage="";
        companionVersion=ProtocolCodec.required(response,"companionVersion");
        updateCapabilities(response);
        logger.info("Companion handshake complete: version {}, protocol {}, capabilities {}",companionVersion,connectionProtocol,capabilityIds);
        connected();
    }
    public boolean itemPreviewsAvailable(){return status==CompanionConnectionStatus.CONNECTED&&previewsSupported;}
    private void updateCapabilities(final JsonObject payload){
        final var previous=capabilityIds;
        final String oldState=rendererState,oldContext=previewContext,oldLanguage=clientLanguage;
        final boolean previousSnapshot=snapshotReady;
        final var oldEnvironment=connectionEnvironment;
        if(payload.has("capabilities")){
            final var ids=new TreeSet<String>();payload.getAsJsonArray("capabilities").forEach(id->ids.add(id.getAsString()));
            capabilityIds=Set.copyOf(ids);
            previewsSupported=ids.contains("item-previews-v1");
            materialsSupported=ids.contains("materials-v1");gregTechRefreshSupported=ids.contains("gtceu-refresh-v1");
        }
        if(payload.has("rendererState"))rendererState=payload.get("rendererState").getAsString();
        if(payload.has("clientLanguage"))clientLanguage=payload.get("clientLanguage").getAsString();
        if(payload.has("previewContext"))previewContext=payload.get("previewContext").getAsString();
        if(payload.has("snapshotReady"))snapshotReady=payload.get("snapshotReady").getAsBoolean();
        if(payload.has("protocolVersion"))connectionProtocol=payload.get("protocolVersion").getAsInt();
        if(payload.has("environment")){
            final var entries=new TreeMap<String,String>();
            payload.getAsJsonObject("environment").entrySet().forEach(e->entries.put(e.getKey(),e.getValue().getAsString()));
            connectionEnvironment=Map.copyOf(entries);
        }
        if(status==CompanionConnectionStatus.CONNECTED&&(!previous.equals(capabilityIds)||!oldState.equals(rendererState)
                ||!oldContext.equals(previewContext)||!oldLanguage.equals(clientLanguage)||previousSnapshot!=snapshotReady||!oldEnvironment.equals(connectionEnvironment)))state(status);
    }
    public boolean itemLocalizationAvailable(){return itemPreviewsAvailable()&&capabilityIds.contains("item-localization-v1");}
    public String clientLanguage(){return clientLanguage;}
    public String capabilitySummary(){
        if(status!=CompanionConnectionStatus.CONNECTED&&status!=CompanionConnectionStatus.SYNCHRONIZING)return "Companion: "+status;
        return "Companion "+companionVersion+" · Protocol "+connectionProtocol+" · Authenticated\nMinecraft "+connectionEnvironment.getOrDefault("minecraftVersion","UNKNOWN")
                +" · Forge "+connectionEnvironment.getOrDefault("loaderVersion","UNKNOWN")+" · "+connectionEnvironment.getOrDefault("physicalDistribution","UNKNOWN")
                +" / "+connectionEnvironment.getOrDefault("sessionType","UNKNOWN")+"\nBuild SHA-256: "+connectionEnvironment.getOrDefault("companionBuild","UNKNOWN")+" · Git: "+connectionEnvironment.getOrDefault("gitRevision","UNKNOWN")
                +"\nRegistry/recipes: "+(snapshotReady?"READY":"Awaiting local world or server status")+" · Renderer: "+rendererState
                +"\nCapabilities: "+new TreeSet<>(capabilityIds)+(lastPreviewError.isBlank()?"":"\nLast preview error: "+lastPreviewError);
    }
    public CompletableFuture<Void> refreshCapabilities(){
        return CompletableFuture.runAsync(()->{
            if(status!=CompanionConnectionStatus.CONNECTED)return;
            try{request(MessageType.PING,new JsonObject(),MessageType.PONG);}
            catch(IOException failure){fail(failure);}
        },worker);
    }
    public String previewContext(){return previewContext;}
    public boolean matchesPreviewSession(final String sessionId) {
        final var current=credentials;
        return itemPreviewsAvailable()&&current!=null&&current.sessionId().equals(sessionId);
    }
    public boolean matchesPreviewInstance(final Path instance){
        return itemPreviewsAvailable()&&instance.equals(previewInstance);
    }
    @Override public String previewUnavailableReason(){
        if(status==CompanionConnectionStatus.CONNECTED)return previewsSupported?"CLIENT_CONNECTED; item-previews-v1 available":switch(rendererState){
            case "DEDICATED_SERVER"->"DEDICATED_SERVER: use the physical Minecraft client for images";
            case "RESOURCE_INITIALIZATION_PENDING","CLIENT_MODULE_PENDING","RESOURCE_RELOAD_IN_PROGRESS","INITIALIZATION_FAILED","CLOSED"->rendererState;
            default->"CLIENT_PREVIEW_CAPABILITY_MISSING: Companion "+companionVersion+" (protocol "+connectionProtocol+") did not advertise item-previews-v1";
        };
        if(status==CompanionConnectionStatus.SYNCHRONIZING)return "CLIENT_SYNCHRONIZING: previews resume after synchronization";
        return "CLIENT_"+status+": connect the running Minecraft client session in Runtime; a saved snapshot is not a live renderer";
    }
    public CompletableFuture<List<ItemPreviewResponse>> itemPreviews(final List<ItemPreviewRequest> items){
        final var requests=List.copyOf(items);if(requests.isEmpty()||requests.size()>4)return CompletableFuture.failedFuture(new IllegalArgumentException("Batch limit: 1..4"));
        previewRequested.addAndGet(requests.size());
        if(!itemPreviewsAvailable()){previewFailed.addAndGet(requests.size());return CompletableFuture.failedFuture(new IllegalStateException(previewUnavailableReason()));}
        if(!previewSlots.tryAcquire()){previewFailed.addAndGet(requests.size());return CompletableFuture.failedFuture(new RejectedExecutionException("Preview queue full"));}
        final var result=new CompletableFuture<List<ItemPreviewResponse>>();previewFutures.add(result);result.whenComplete((value,error)->{previewFutures.remove(result);if(error!=null)previewFailed.addAndGet(requests.size());});
        try{worker.execute(()->{
            try{
                if(result.isDone())return;if(!itemPreviewsAvailable())throw new PreviewUnavailable(previewUnavailableReason());
                final var payload=new JsonObject();payload.add("items",ProtocolCodec.GSON.toJsonTree(requests));socket.setSoTimeout(6000);
                final var response=request(MessageType.ITEM_PREVIEW_REQUEST,payload,MessageType.ITEM_PREVIEW_RESPONSE);
                if(!response.keySet().equals(Set.of("items"))||!response.get("items").isJsonArray()||response.getAsJsonArray("items").size()!=requests.size())throw new ProtocolException("Invalid preview batch response");
                final var rows=new ArrayList<ItemPreviewResponse>();int index=0;
                for(final var item:response.getAsJsonArray("items")){final var row=ProtocolCodec.GSON.fromJson(item,ItemPreviewResponse.class);if(!row.request().equals(requests.get(index++)))throw new ProtocolException("Preview identity mismatch");rows.add(row);if(row.status().equals("READY")){previewContext=row.context();previewTransferred.incrementAndGet();}else{lastPreviewError=row.diagnostic();previewFailed.incrementAndGet();}}
                result.complete(List.copyOf(rows));
            }catch(PreviewUnavailable unavailable){lastPreviewError=unavailable.getMessage();result.completeExceptionally(unavailable);}
            catch(Exception failure){closeSocket();state(cancelled?CompanionConnectionStatus.DISCONNECTED:CompanionConnectionStatus.ERROR);result.completeExceptionally(failure);}
            finally{previewSlots.release();final var connected=socket;if(connected!=null)try{connected.setSoTimeout(15000);}catch(IOException ignored){}}
        });}catch(RejectedExecutionException ended){previewSlots.release();result.completeExceptionally(ended);}return result.orTimeout(8,TimeUnit.SECONDS);
    }
    public CompletableFuture<Snapshot> synchronize(final Consumer<String> progress) {
        return CompletableFuture.supplyAsync(()->{
            final long started=System.nanoTime();
            try {
                if(status!=CompanionConnectionStatus.CONNECTED)throw new IOException("Connect before synchronization");cancelled=false;state(CompanionConnectionStatus.SYNCHRONIZING);
                logger.info("Runtime snapshot collection started");
                final long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(300);
                final var registries=dataset(MessageType.GET_REGISTRIES,MessageType.REGISTRY_DATA,Registry.class,progress,deadline,256L*1024*1024);
                final var tags=dataset(MessageType.GET_TAGS,MessageType.TAG_DATA,Tag.class,progress,deadline,256L*1024*1024-registries.completion().get("bytes").getAsLong());
                final var recipes=dataset(MessageType.GET_RECIPES,MessageType.RECIPE_DATA,Recipe.class,progress,deadline,256L*1024*1024-registries.completion().get("bytes").getAsLong()-tags.completion().get("bytes").getAsLong());
                final var mods=dataset(MessageType.GET_MOD_LIST,MessageType.MOD_LIST_DATA,Mod.class,progress,deadline,256L*1024*1024-registries.completion().get("bytes").getAsLong()-tags.completion().get("bytes").getAsLong()-recipes.completion().get("bytes").getAsLong());
                final var materials=materialsSupported?dataset(MessageType.GET_MATERIALS,MessageType.MATERIAL_DATA,Material.class,progress,deadline,256L*1024*1024-registries.completion().get("bytes").getAsLong()-tags.completion().get("bytes").getAsLong()-recipes.completion().get("bytes").getAsLong()-mods.completion().get("bytes").getAsLong()):null;
                final var base=registries.completion();for(final var other:List.of(tags.completion(),recipes.completion(),mods.completion()))if(!other.get("snapshotId").equals(base.get("snapshotId"))||!other.get("environment").equals(base.get("environment")))throw new ProtocolException("Environment changed during synchronization");
                final var environment=ProtocolCodec.GSON.fromJson(base.get("environment"),Environment.class);
                if(materials!=null&&(!materials.completion().get("snapshotId").equals(base.get("snapshotId"))||!materials.completion().get("environment").equals(base.get("environment"))))throw new ProtocolException("Material environment changed during synchronization");
                if(!environment.sessionId().equals(credentials.sessionId())
                        ||runtimeProfiles.stream().noneMatch(profile->profile.matches(environment)))
                    throw new ProtocolException("Unsupported or mismatched runtime environment");
                final var ping=request(MessageType.PING,new JsonObject(),MessageType.PONG);if(!ping.get("ready").getAsBoolean()||ping.get("generation").getAsLong()!=environment.generation())throw new ProtocolException("Runtime reloaded during synchronization");
                final var diagnostics=new ArrayList<String>();base.getAsJsonArray("diagnostics").forEach(d->diagnostics.add(d.getAsString()));
                if(!materialsSupported)diagnostics.add("Companion does not support materials-v1; material catalog requires an updated Companion");
                final var result=new Snapshot(materialsSupported?2:1,ProtocolCodec.required(base,"snapshotId"),true,environment,registries.records(),tags.records(),recipes.records(),mods.records(),diagnostics,materials==null?List.of():materials.records());
                logger.info("Runtime snapshot collected: {} registry records, {} tags, {} recipes, {} mods, {} materials in {} ms",
                        result.registries().size(),result.tags().size(),result.recipes().size(),result.mods().size(),result.materials().size(),
                        TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-started));
                connected();return result;
            }catch(Exception failure){fail(failure);throw new AssertionError("unreachable");}
            finally{if(status==CompanionConnectionStatus.SYNCHRONIZING){closeSocket();state(cancelled?CompanionConnectionStatus.DISCONNECTED:CompanionConnectionStatus.ERROR);}}
        },worker);
    }
    public boolean gregTechRefreshAvailable() {
        return status==CompanionConnectionStatus.CONNECTED && gregTechRefreshSupported;
    }

    public CompletableFuture<Snapshot> refreshGregTech(final Snapshot base,final Consumer<String> progress) {
        return CompletableFuture.supplyAsync(()->{
            if(!gregTechRefreshAvailable())throw new CompletionException(new IOException("Connect an updated Companion for GTCEu refresh"));
            final long started=System.nanoTime();
            try {
                cancelled=false;
                state(CompanionConnectionStatus.SYNCHRONIZING);
                logger.info("GTCEu runtime refresh started");
                final var data=dataset(MessageType.GET_GTCEU,MessageType.GTCEU_DATA,GregTechRow.class,progress,
                        System.nanoTime()+TimeUnit.SECONDS.toNanos(300),256L*1024*1024);
                final var meta=data.completion();
                final var environment=ProtocolCodec.GSON.fromJson(meta.get("environment"),Environment.class);
                if(!environment.sessionId().equals(credentials.sessionId()) || runtimeProfiles.stream().noneMatch(profile->profile.matches(environment)))
                    throw new ProtocolException("Unsupported or mismatched GTCEu runtime environment");
                final var ping=request(MessageType.PING,new JsonObject(),MessageType.PONG);
                if(!ping.get("ready").getAsBoolean()||ping.get("generation").getAsLong()!=environment.generation())
                    throw new ProtocolException("Runtime reloaded during GTCEu refresh");
                final var diagnostics=new ArrayList<String>();
                meta.getAsJsonArray("diagnostics").forEach(message->diagnostics.add(message.getAsString()));
                final String id=ProtocolCodec.required(meta,"snapshotId");
                final var refresh=new GregTechSnapshotRefresh();
                final Snapshot merged;
                if(base==null) {
                    if(!meta.has("mods"))throw new ProtocolException("Updated Companion required to refresh GTCEu without a compatible base snapshot");
                    final var mods=new ArrayList<Mod>();
                    meta.getAsJsonArray("mods").forEach(row->mods.add(ProtocolCodec.GSON.fromJson(row,Mod.class)));
                    merged=refresh.standalone(id,environment,data.records(),diagnostics,mods);
                } else merged=refresh.merge(base,id,environment,data.records(),diagnostics);
                logger.info("GTCEu runtime refresh completed: {} evidence records, {} diagnostics in {} ms",data.records().size(),
                        diagnostics.size(),TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-started));
                connected();
                return merged;
            } catch(Exception failure) { fail(failure);throw new AssertionError("unreachable"); }
        },worker);
    }

    private <T> RecordTransfer.Received<T> dataset(final MessageType request,final MessageType response,final Class<T> type,final Consumer<String> progress,final long deadline,final long byteBudget)throws IOException {
        if(cancelled)throw new InterruptedIOException("Synchronization cancelled");progress.accept("Receiving "+request.name());final String id=UUID.randomUUID().toString();
        logger.debug("Runtime request {} awaiting {}",request,response);
        final var payload=new JsonObject();
        if(request==MessageType.GET_REGISTRIES&&gregTechRefreshSupported)payload.addProperty("includeGregTechMachines",true);
        codec.write(socket.getOutputStream(),new ProtocolMessage(request,id,payload));
        final long[] lastKeepalive={System.nanoTime()};
        return new RecordTransfer(byteBudget).receive(()->{
            if(cancelled||System.nanoTime()>deadline)throw new SocketTimeoutException("Synchronization deadline exceeded");
            if(System.nanoTime()-lastKeepalive[0]>=syncKeepaliveNanos&&pendingKeepalives.isEmpty()) {
                final String ping=UUID.randomUUID().toString();pendingKeepalives.add(ping);lastKeepalive[0]=System.nanoTime();codec.write(socket.getOutputStream(),new ProtocolMessage(MessageType.PING,ping,new JsonObject()));
            }
            return readMessage();
        },id,response,type,p->progress.accept(p.has("stage")?p.get("stage").getAsString():"Synchronizing"));
    }
    private JsonObject request(final MessageType type,final JsonObject payload,final MessageType expected)throws IOException {
        final String id=UUID.randomUUID().toString();codec.write(socket.getOutputStream(),new ProtocolMessage(type,id,payload));if(type==MessageType.ITEM_PREVIEW_REQUEST)previewSent.addAndGet(payload.getAsJsonArray("items").size());final var response=readMessage();if(type==MessageType.ITEM_PREVIEW_REQUEST&&response.requestId().equals(id)&&(response.messageType()==MessageType.ITEM_PREVIEW_ERROR||response.messageType()==MessageType.ERROR))throw new PreviewUnavailable(response.payload().has("code")?response.payload().get("code").getAsString():"Preview temporarily unavailable");if(!response.requestId().equals(id)||response.messageType()!=expected)throw new ProtocolException("Unexpected response to "+type);if(type==MessageType.PING)updateCapabilities(response.payload());return response.payload();
    }
    private ProtocolMessage readMessage() throws IOException {
        while(true) {
            final var message=codec.read(socket.getInputStream());
            if(!pendingKeepalives.remove(message.requestId()))return message;
            if(message.messageType()!=MessageType.PONG||!message.payload().has("ready")||!message.payload().get("ready").getAsBoolean())throw new ProtocolException("Runtime stopped during synchronization keepalive");
        }
    }
    private synchronized void connected(){if(cancelled||socket==null||socket.isClosed())throw new CancellationException("Connection cancelled");state(CompanionConnectionStatus.CONNECTED);}
    private void fail(final Exception failure){if(!cancelled)logger.warn("Desktop Companion request failed ({})",failure.getClass().getSimpleName());closeSocket();state(cancelled?CompanionConnectionStatus.DISCONNECTED:CompanionConnectionStatus.ERROR);throw new CompletionException(cancelled?new CancellationException("Synchronization cancelled"):failure);}
    public synchronized void disconnect(){connectionRevision.incrementAndGet();cancelled=true;closeSocket();previewInstance=null;previewFutures.forEach(f->f.completeExceptionally(new CancellationException("Preview connection closed")));previewFutures.clear();state(CompanionConnectionStatus.DISCONNECTED);}
    public void cancelSynchronization(){disconnect();}
    private void closeSocket(){final var current=socket;socket=null;if(current!=null)try{current.close();}catch(IOException ignored){}}
    @Override public void close(){disconnect();heartbeat.shutdownNow();worker.shutdownNow();}
}
