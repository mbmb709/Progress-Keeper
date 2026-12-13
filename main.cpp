#include <Geode/Geode.hpp>
#include <Geode/modify/EditorUI.hpp>
#include <Geode/utils/async.hpp>
#include <Geode/utils/web.hpp>
#include <unordered_map>
#include <sstream>
using namespace geode::prelude;
using Counts = std::unordered_map<std::string,int>;
class $modify(DuoUI, EditorUI) {
    struct Fields {
        async::TaskHolder<web::WebResponse> task;
        Counts known;
        std::string url, code, pending;
        int rev=0;
        float elapsed=0;
        size_t cursor=0;
        std::string queued;
        bool active=false, busy=false;
        CCLabelBMFont* label=nullptr;
    };
    bool init(LevelEditorLayer* layer) {
        if (!EditorUI::init(layer)) return false;
        // A scaled full-screen CCMenu can move its origin off screen.
        auto win=CCDirector::sharedDirector()->getWinSize();
        auto menu=CCMenu::create();
        menu->setID("duo-editor-menu");
        menu->setPosition({win.width*.5f,win.height-49.f});
        auto sprite=ButtonSprite::create("DUO");
        sprite->setScale(.68f);
        auto button=CCMenuItemSpriteExtra::create(sprite,this,menu_selector(DuoUI::toggleDuo));
        button->setID("duo-editor-button");
        button->setPosition({0.f,0.f});
        menu->addChild(button);
        addChild(menu,1000);
        auto label=CCLabelBMFont::create("","goldFont.fnt");
        label->setScale(.45f);
        label->setPosition({win.width*.5f,win.height-74.f});
        addChild(label,1001);
        m_fields->label=label;
        schedule(schedule_selector(DuoUI::syncDuo),0.05f);
        return true;
    }
    Counts scan() {
        Counts result; result.reserve(m_editorLayer->m_objects->count());
        for(auto o:CCArrayExt<GameObject*>(m_editorLayer->m_objects)){
            auto s=o->getSaveString(m_editorLayer);
            if(s.ends_with(';')) s.pop_back();
            if(!s.empty()) ++result[s];
        }
        return result;
    }
    void stopDuo(std::string msg) {
        auto& f=*m_fields.operator->();
        f.active=false;
        f.label->setString("");
        FLAlertLayer::create("Duo Editor",msg,"OK")->show();
    }
    void toggleDuo(CCObject*) {
        auto& f=*m_fields.operator->();
        if(f.busy){f.label->setString("Sync...");return;}
        if(f.active){stopDuo("Disconnected. Save your copy locally.");return;}
        f.url=Mod::get()->getSettingValue<std::string>("server");
        f.code=Mod::get()->getSettingValue<std::string>("room");
        if(!f.code.empty() && m_editorLayer->m_objects->count()){
            stopDuo("Join from an empty level only.");return;
        }
        f.cursor=0; f.queued.clear(); f.elapsed=5; f.known.clear(); f.pending.clear(); f.rev=0; f.active=true;
        f.label->setString("Wait");
        syncDuo(0);
    }
    void syncDuo(float dt) {
        auto& f=*m_fields.operator->();
        if(!f.active || f.busy || m_editorLayer->m_playbackActive) return;
        auto count=m_editorLayer->m_objects->count();
        if(count>100000){stopDuo("Limit 100000 objects.");return;}
        f.elapsed+=dt;
        if(!f.queued.empty()){
            size_t end=f.cursor;
            unsigned n=0;
            while(end<f.queued.size() && n<500){
                auto sep=f.queued.find(';',end);
                if(sep==std::string::npos){stopDuo("Invalid data.");return;}
                end=sep+1; ++n;
            }
            if(count+n>100000){stopDuo("Limit 100000 objects.");return;}
            m_editorLayer->createObjectsFromString(f.queued.substr(f.cursor,end-f.cursor),true,true);
            if(m_editorLayer->m_objects->count()!=count+n){
                stopDuo("Import incomplete. Rejoin using a new empty level.");return;
            }
            f.cursor=end;
            if(end==f.queued.size()){
                f.queued.clear(); f.cursor=0; f.label->setString(f.code.c_str());
            } else f.label->setString((std::to_string(100*end/f.queued.size())+"%").c_str());
            return;
        }
        if(!f.pending.empty()){
            if((f.pending.starts_with("-") || f.pending.find("\n-")!=std::string::npos) && (m_selectedObject || (m_selectedObjects && m_selectedObjects->count()))) {
                f.label->setString("Deselect");return;
            }
            std::istringstream input(f.pending);
            std::string line, additions;
            Counts remove;
            size_t added=0;
            while(std::getline(input,line)){
                if(line.size()<4 || line[1]!='1' || line[2]!=',' || line.find(';')!=std::string::npos){
                    stopDuo("Invalid data.");return;
                }
                if(line[0]=='+'){++added; additions+=line.substr(1)+";"; ++f.known[line.substr(1)];}
                else if(line[0]=='-'){++remove[line.substr(1)]; --f.known[line.substr(1)];}
                else {stopDuo("Invalid change.");return;}
            }
            std::vector<GameObject*> gone;
            if(!remove.empty()) for(auto o:CCArrayExt<GameObject*>(m_editorLayer->m_objects)){
                auto s=o->getSaveString(m_editorLayer);
                if(s.ends_with(';')) s.pop_back();
                auto it=remove.find(s);
                if(it!=remove.end() && it->second>0){--it->second;gone.push_back(o);}
            }
            if(count-gone.size()+added>100000){stopDuo("Limit 100000 objects.");return;}
            if(!gone.empty()){
                if(m_editorLayer->m_undoObjects) m_editorLayer->m_undoObjects->removeAllObjects();
                if(m_editorLayer->m_redoObjects) m_editorLayer->m_redoObjects->removeAllObjects();
                for(auto o:gone) m_editorLayer->removeObject(o,true);
            }
            f.queued=std::move(additions);
            f.pending.clear();
            if(!f.queued.empty()){f.label->setString("Loading"); return;}
            f.label->setString(f.code.c_str());
        }
        if(f.elapsed<(count>20000?3.f:1.f)) return;
        f.elapsed=0;
        auto current=scan();
        std::string body=(f.code.empty()?"HOST":f.code)+" "+std::to_string(f.rev)+"\n";
        for(auto const& [s,n]:f.known)
            for(int i=current.contains(s)?current.at(s):0;i<n;++i) body+="-"+s+"\n";
        for(auto const& [s,n]:current)
            for(int i=f.known.contains(s)?std::max(0,f.known.at(s)):0;i<n;++i) body+="+"+s+"\n";
        f.known=std::move(current);
        f.busy=true;
        web::WebRequest req;
        req.bodyString(body);
        f.task.spawn(req.post(f.url+"/sync"),[this](web::WebResponse response){
            auto& state=*m_fields.operator->();
            state.busy=false;
            if(!response.ok()){stopDuo("Check server, room code or object limit.");return;}
            std::istringstream in(response.string().unwrapOr(""));
            std::string code;
            int rev;
            if(!(in>>code>>rev) || code.size()!=10 || rev<state.rev || in.get()!='\n'){
                stopDuo("Bad server response.");return;
            }
            state.code=code; state.rev=rev;
            std::getline(in,state.pending,'\0');
            state.label->setString(code.c_str());
        });
    }
};
